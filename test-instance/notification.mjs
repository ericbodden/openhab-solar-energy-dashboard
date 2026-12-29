// The evening notification in a real openHAB, with fake-connector/ in place of the Cloud Connector: nothing is ever sent.
// node notification.mjs zone          time zone in which it is evening now, for oh.sh start --tz
// node notification.mjs <base> <name of the instance>
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
const [base, name] = process.argv.slice(2), here = fileURLToPath(new URL(".", import.meta.url));
if (base === "zone") {
    let offset = 18 - new Date().getUTCHours();
    if (offset > 14) offset -= 24;
    console.log(`Etc/GMT${offset > 0 ? "-" : "+"}${Math.abs(offset)}`); // the sign is the other way round in these names
    process.exit();
}
const work = `${here}work/${name}`, build = `${work}/fake-connector`, sent = `${work}/userdata/notifications.txt`;
const run = (command, ...args) => execFileSync(command, args, { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"], env: { ...process.env, OH_NAME: name } });
const headers = { Authorization: `Basic ${Buffer.from("admin:admin").toString("base64")}`, "Content-Type": "application/json" };
const configure = async (service, values) => {
    const r = await fetch(`${base}/rest/services/${service}/config`, { method: "PUT", headers, body: JSON.stringify(values) });
    assert.ok(r.ok, `${service}: ${r.status}`);
};
const notification = (on) => configure("org.openhab.solarenergydashboard", { notification: on });
const sleep = (s) => new Promise((r) => setTimeout(r, s * 1000));
const until = async (seconds, what, condition) => {
    for (let i = 0; i < seconds; i++) { if (await condition()) return; await sleep(1); }
    assert.fail(`no ${what} after ${seconds} s`);
};
const lines = () => (existsSync(sent) ? readFileSync(sent, "utf8").trim().split("\n") : []);
const log = () => readFileSync(`${work}/userdata/logs/openhab.log`, "utf8");

/** Place on the equator where the sun sets in so many seconds */
const place = (seconds) => {
    const time = Date.now() + seconds * 1000, day = (time - Date.UTC(2000, 0, 1, 12)) / 86400000, rad = Math.PI / 180;
    const mean = (280.46 + 0.9856474 * day) % 360, anomaly = (357.528 + 0.9856003 * day) * rad;
    const ecliptic = (mean + 1.915 * Math.sin(anomaly) + 0.02 * Math.sin(2 * anomaly)) * rad, tilt = 23.439 * rad;
    const right = Math.atan2(Math.cos(tilt) * Math.sin(ecliptic), Math.cos(ecliptic)) / rad;
    const equation = 4 * ((((mean - right) % 360) + 540) % 360 - 180); // minutes
    const declination = Math.asin(Math.sin(tilt) * Math.sin(ecliptic));
    const half = Math.acos(Math.cos(90.833 * rad) / Math.cos(declination)) / rad;
    const minutes = (time / 60000) % 1440;
    const longitude = (720 - equation + 4 * half - minutes) / 4;
    return `0,${((((longitude + 180) % 360) + 360) % 360 - 180).toFixed(4)}`;
};

// the fake has the same signatures as the real connector
mkdirSync(build, { recursive: true });
run("javac", "--release", "21", "-d", build, `${here}fake-connector/NotificationAction.java`);
const cache = `${here}work/cache/org.openhab.io.openhabcloud-5.3.0.jar`;
if (!existsSync(cache)) run("curl", "-sSfL", "-o", cache, "https://openhab.jfrog.io/artifactory/libs-release/org/openhab/addons/bundles/org.openhab.io.openhabcloud/5.3.0/org.openhab.io.openhabcloud-5.3.0.jar");
const methods = (path) => run("javap", "-public", "-cp", path, "org.openhab.io.openhabcloud.NotificationAction").split("\n").filter((l) => /static .* send\w*Notification\(/.test(l)).map((l) => l.trim());
const real = methods(cache);
assert.equal(methods(build).length, 2);
methods(build).forEach((m) => assert.ok(real.includes(m), `the real connector has no ${m}`));

// without the connector there is a hint in the log
assert.doesNotMatch(log(), /Cloud Connector/);
await notification(true);
await until(60, "hint in the log", () => /needs the openHAB Cloud Connector/.test(log()));
await notification(false);
await sleep(25);

// exactly one at sunset, with the values of the page
writeFileSync(`${build}/MANIFEST.MF`, "Bundle-ManifestVersion: 2\nBundle-SymbolicName: org.openhab.io.openhabcloud\nBundle-Version: 5.3.0\n");
run("jar", "--create", "--file", `${work}/addons/fake-connector.jar`, "--manifest", `${build}/MANIFEST.MF`, "-C", build, "org");
await configure("org.openhab.i18n", { location: place(100) });
await sleep(20); // for the bundle to start
await notification(true);
await sleep(30);
assert.deepEqual(lines(), [], "nothing before the sunset");
await until(150, "notification", () => lines().length);
const live = await (await fetch(`${base}/rest/solarenergydashboard/live`, { headers })).json();
const [to, message, ...rest] = lines()[0].split("|");
console.log(to, "|", message);
assert.equal(to, "all");
assert.deepEqual(rest, ["oh:solarplant", "solarenergydashboard", "Solar Energy Dashboard", "solarenergydashboard", "ui:/solarenergydashboard/index.html", "null", "null", "null", "null"]);
const [pv, own] = [...message.matchAll(/\d+(?:[.,]\d+)?/g)].map((m) => Number(m[0].replace(",", ".")));
assert.match(message, /^Today's solar energy: .* kWh\. .* % of the consumption self-supplied\.$/);
assert.ok(Math.abs(pv - live.today.pv) < 0.2, `solar ${pv}, page ${live.today.pv}`);
assert.ok(Math.abs(own - (1 - live.today.import / live.today.home) * 100) < 2, `self-supplied ${own}`);

// neither a restart of the add-on nor switching it off and on sends another one
run(`${here}oh.sh`, "deploy");
await sleep(15);
await until(60, "restart", async () => (await fetch(`${base}/rest/solarenergydashboard/info`, { headers })).ok);
await sleep(40);
await notification(false);
await sleep(25);
await notification(true);
await sleep(30);
assert.equal(lines().length, 1, lines().join("\n"));
rmSync(build, { recursive: true });
console.log("notification: ok");
