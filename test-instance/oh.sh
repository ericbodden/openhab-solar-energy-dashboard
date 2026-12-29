#!/bin/bash
# Real openHAB in Docker for tests. Usage: oh.sh start <scenario> [--login] [--tz Zone] | feed [seconds] | compare | addon <bundle> | deploy | log | stop
# Scenarios with a simulate.map get an invented history (OH_DAYS days) with known energy; compare checks the add-on against it.
# Scenarios are the folders in test-instance/scenarios. --login turns implicitUserRole off.
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); ROOT=$(dirname "$HERE")
NAME=${OH_NAME:-solarenergydashboard-oh}; PORT=${OH_PORT:-8080}
WORK=${OH_WORK:-$HERE/work}/$NAME; CACHE=${OH_CACHE:-$HERE/work/cache}
IMAGE=openhab/openhab:5.3.0
REPO=https://openhab.jfrog.io/artifactory/libs-release/org/openhab

jar() { ls "$ROOT"/target/org.openhab.ui.solarenergydashboard-*.jar | grep -v sources | head -1; }
deploy() { rm -f "$WORK"/addons/org.openhab.ui.solarenergydashboard*; install -m 644 "$(jar)" "$WORK/addons/org.openhab.ui.solarenergydashboard.jar"; }
fetch() { # path of a bundle below $REPO, without version
    local f; f=$(basename "$1")-5.3.0.jar; mkdir -p "$CACHE"
    [ -f "$CACHE/$f" ] || { curl -sSfL "$REPO/$1/5.3.0/$f" -o "$CACHE/$f.$$"; mv "$CACHE/$f.$$" "$CACHE/$f"; } # several instances may start at once
    install -m 644 "$CACHE/$f" "$WORK/addons/"
}
simulate() { java ${STATE:+-Dstate="$STATE"} -cp "$CACHE/org.openhab.persistence.rrd4j-5.3.0.jar" "$HERE/Simulate.java" "$@"; }
wait_for() { # seconds, command
    local n=$1; shift
    for _ in $(seq "$n"); do "$@" >/dev/null 2>&1 && return 0; sleep 1
        [ -z "${STARTED:-}" ] || docker ps -q -f "name=^$NAME\$" | grep -q . || break; done
    echo "Timeout: $*" >&2
    # what openHAB is doing: its log, and the stacks of all threads that belong to openHAB, the add-on or a lock
    docker exec "$NAME" sh -c 'kill -3 $(pgrep -x java | head -1)' >&2 || true; sleep 2
    docker logs "$NAME" 2>&1 | grep -v '^+' | grep -B 25 -E 'BLOCKED|openhab|deadlock' | tail -150 >&2 || true
    tail -40 "$WORK/userdata/logs/openhab.log" >&2 || true; uptime >&2; df -h / | tail -1 >&2; return 1
}
console() { docker exec "$NAME" /openhab/runtime/bin/client -p habopen "$@" 2>&1; }

case ${1:-} in
start)
    scenario=$2; shift 2; implicit=true; tz=Europe/Berlin
    while [ $# -gt 0 ]; do case $1 in --login) implicit=false ;; --tz) tz=$2; shift ;; *) echo "unknown $1" >&2; exit 2 ;; esac; shift; done
    docker info >/dev/null 2>&1 || { (dockerd >/tmp/dockerd.log 2>&1 &); wait_for 30 docker info; }
    docker rm -f "$NAME" >/dev/null 2>&1 || true
    rm -f "$HERE/work/session-$PORT.json" # the login of an earlier instance
    rm -rf "$WORK"; mkdir -p "$WORK"/{addons,conf,userdata}
    cp -r "$HERE/scenarios/$scenario/." "$WORK/conf/"
    mkdir -p "$WORK/conf/services" "$WORK/conf/persistence"
    cat >> "$WORK/conf/services/runtime.cfg" <<EOF
org.openhab.i18n:timezone=$tz
org.openhab.i18n:language=en
org.openhab.i18n:region=DE
org.openhab.restauth:implicitUserRole=$implicit
org.openhab.restauth:allowBasicAuth=true
EOF
    [ -z "${EVCC_PORT:-}" ] || sed -i "s/port=7070/port=$EVCC_PORT/" "$WORK"/conf/things/*.things
    # without a configuration rrd4j does not store anything
    printf 'Strategies {\n    everyMinute : "0 * * * * ?"\n}\nItems {\n    * : strategy = everyMinute, restoreOnStartup\n}\n' > "$WORK/conf/persistence/rrd4j.persist"
    # minimal package without online access; everything needed is dropped into addons/
    printf 'package = minimal\nremote = false\n' > "$WORK/conf/services/addons.cfg"
    fetch addons/bundles/org.openhab.persistence.rrd4j
    [ ! -f "$WORK/conf/bundles.txt" ] || while read -r b; do [ -z "$b" ] || fetch "$b"; done < "$WORK/conf/bundles.txt"
    # the image only fills an empty folder, so do it here before adding the history
    docker run --rm --entrypoint sh -v "$WORK/userdata:/target" "$IMAGE" -c "cp -r /openhab/dist/userdata/. /target/ && chmod -R a+rwX /target"
    if [ -f "$WORK/conf/simulate.map" ]; then
        simulate history "$WORK/conf/simulate.map" "$WORK/history" "${OH_DAYS:-450}" "$tz"
        mkdir -p "$WORK/userdata/persistence/rrd4j"; cp "$WORK"/history/*.rrd "$WORK/userdata/persistence/rrd4j/"
    fi
    echo "$tz" > "$WORK/tz"
    [ -n "${OH_NO_DEPLOY:-}" ] || deploy
    chmod -R a+rwX "$WORK" 2>/dev/null || true # files of the image belong to root
    docker run -d --name "$NAME" -p "$PORT:8080" --add-host host.docker.internal:host-gateway \
        -v "$WORK/addons:/openhab/addons" -v "$WORK/conf:/openhab/conf" -v "$WORK/userdata:/openhab/userdata" "$IMAGE" >/dev/null
    STARTED=1
    wait_for 180 curl -sf "http://localhost:$PORT/rest/"
    [ -n "${OH_NO_DEPLOY:-}" ] || wait_for 120 sh -c "curl -s -o /dev/null -w '%{http_code}' http://localhost:$PORT/solarenergydashboard/index.html | grep -q 200"
    [ -n "${OH_NO_DEPLOY:-}" ] || wait_for 60 sh -c "curl -s -o /dev/null -w '%{http_code}' http://localhost:$PORT/rest/solarenergydashboard/info | grep -qE '200|401'"
    wait_for 60 sh -c "docker exec $NAME /openhab/runtime/bin/client -p habopen 'openhab:users add admin admin administrator' | grep -qiE 'created|added|exist'"
    echo "openHAB ready: http://localhost:$PORT (scenario $scenario, implicitUserRole=$implicit, $tz)" ;;
feed) # keep sending current values, for the given number of seconds
    STATE="$WORK/history/state.txt" simulate live "$WORK/conf/simulate.map" "http://localhost:$PORT" "$(cat "$WORK/tz")" "${2:-3600}" ;;
compare) node "$HERE/compare.mjs" "http://localhost:$PORT" "$WORK/history/truth.json" ;;
addon) fetch "$2"; echo "added $2" ;;
deploy) deploy; echo "deployed" ;;
log) cat "$WORK/userdata/logs/openhab.log" ;;
console) shift; console "$@" ;;
stop) docker rm -f "$NAME" >/dev/null; echo "stopped" ;;
*) sed -n 2,4p "$0"; exit 2 ;;
esac
