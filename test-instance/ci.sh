#!/bin/bash
# One group of tests against a real openHAB, as run by GitHub Actions. ci.sh dashboard|login|nobattery|evcc|channels|notification
# Needs the built JAR in target/, Docker, Java 21, Node.js and Playwright with Chromium. Logs and pictures end up in work/report.
set -euo pipefail
cd "$(dirname "$0")"
REPORT=work/report; mkdir -p "$REPORT"
STARTED=()
start() { # name port scenario [options]
    export OH_NAME=$1 OH_PORT=$2; shift 2
    STARTED+=("$OH_NAME"); ./oh.sh start "$@"
}
feed() { ./oh.sh feed 900 >/dev/null 2>&1 & sleep 8; }
finish() {
    local code=$? n
    for n in "${STARTED[@]}"; do
        cp "work/$n/userdata/logs/openhab.log" "$REPORT/$n.log" 2>/dev/null || true
        # the hint about the missing connector belongs to the test of the notification
        if grep -E ' (ERROR|WARN) .*solarenergydashboard' "$REPORT/$n.log" 2>/dev/null | { [ "$n" = ci-notification ] && grep -v 'needs the openHAB Cloud Connector' || cat; } | grep .; then echo "FAILED: problems in the log of $n"; code=1; fi
        docker rm -f "$n" >/dev/null 2>&1 || true
    done
    jobs -p | xargs -r kill 2>/dev/null || true
    exit $code
}
trap finish EXIT
B=http://localhost

case ${1:-} in
dashboard)
    OH_DAYS=90 start ci-dashboard 8080 sungrow; feed
    ./oh.sh compare
    node login.mjs $B:8080 open "$REPORT"
    node shots.mjs $B:8080 "$REPORT" 'live-de=lang=de&theme=light@360' 'live-en=lang=en&theme=dark@400' 'day-de=period=day&lang=de&theme=dark@360' \
        'day-en=period=day&lang=en@1000@#chart,0.5,0.3' 'week=period=week&lang=en@360' 'month=period=month&lang=de@400@[data-value=usage]' \
        'year=period=year&lang=de&theme=dark@760' 'total=period=total&lang=en@360' 'setup=lang=de@360@#check'
    node landscape.mjs $B:8080 "$REPORT"
    node embed.mjs $B:8080 "$REPORT"
    node pages.mjs $B:8080 "$REPORT"
    node phone.mjs $B:8080 "$REPORT" # needs the page from pages.mjs
    node settings.mjs $B:8080 "$REPORT" ;;
login)
    OH_DAYS=5 start ci-login 8080 sungrow --login & first=$!
    STARTED=(ci-login); OH_DAYS=5 start ci-empty 8081 empty --login
    wait $first
    node login.mjs $B:8080 locked "$REPORT"
    OH_NAME=ci-empty OH_PORT=8081 node shots.mjs $B:8081 "$REPORT" 'logged-out=lang=de@360' ;;
nobattery) # more than 380 days, as rrd4j then only has hourly values
    OH_DAYS=430 start ci-nobattery 8080 nobattery; feed
    ./oh.sh compare
    node shots.mjs $B:8080 "$REPORT" 'nobattery-live=lang=de@360' 'nobattery-day=period=day&lang=en@360' 'nobattery-year=period=year&lang=en@400' ;;
evcc)
    OH_DAYS=60 start ci-evcc 8080 evcc; feed
    ./oh.sh compare
    node shots.mjs $B:8080 "$REPORT" 'evcc-live=lang=en@360' 'evcc-day=period=day&lang=de@400'
    ./oh.sh addon addons/bundles/org.openhab.persistence.inmemory
    for _ in $(seq 90); do curl -s -u admin:admin $B:8080/rest/persistence | grep -q inmemory && break; sleep 1; done
    node changes-only.mjs $B:8080 ;;
channels)
    docker run -d --name evcc-demo -p 7072:7070 evcc/evcc:0.321.1 evcc --demo >/dev/null; STARTED+=(evcc-demo)
    EVCC_PORT=7072 start ci-evcc-demo 8082 evcc-demo # real evcc with the real binding
    node evcc-demo.mjs $B:8082 $B:7072 2
    node fake-evcc.mjs 7071 evcc-demo.json > "$REPORT/fake-evcc-state.log" 2>&1 &
    EVCC_PORT=7071 start ci-evcc-state 8083 evcc-demo
    node evcc-state.mjs $B:8083 evcc-demo.json
    node fake-evcc.mjs 7070 > "$REPORT/fake-evcc.log" 2>&1 &
    start ci-evcc-binding 8080 evcc-binding
    node evcc-binding.mjs $B:8080
    OH_DAYS=5 start ci-double 8081 double
    node double.mjs $B:8081 ;;
notification) # in a time zone where it is evening now
    OH_DAYS=5 start ci-notification 8080 sungrow --tz "$(node notification.mjs zone)"; feed
    node notification.mjs $B:8080 ci-notification ;;
*) sed -n 2,3p "$0"; exit 2 ;;
esac
echo "$1: all passed"
