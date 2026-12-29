// The add-on with the real binding and a real evcc in demo mode (docker run -p 7070:7070 evcc/evcc:0.321.1 evcc --demo).
// Compares power, signs and the energy recorded meanwhile with the API of evcc. node evcc-demo.mjs <openHAB> <evcc> [minutes]
import assert from "node:assert/strict";
const [base, evcc, minutes = "4"] = process.argv.slice(2);
const headers = { Authorization: `Basic ${Buffer.from("admin:admin").toString("base64")}`, "Content-Type": "text/plain" };
const json = async (path) => (await fetch(`${base}/rest/${path}`, { headers })).json();
const pause = (s) => new Promise((f) => setTimeout(f, s * 1000));
const until = async (what, seconds, check) => {
    for (let i = 0; i < seconds; i++) { const r = await check().catch(() => null); if (r) return r; await pause(1); }
    throw new Error(`timeout: ${what}`);
};
const state = async () => {
    const answer = await (await fetch(`${evcc}/api/state`)).json(), s = answer.result ?? answer;
    const cars = s.loadpoints.filter((l) => !l.chargerFeatureHeating).reduce((a, l) => a + l.chargePower, 0);
    const all = s.loadpoints.reduce((a, l) => a + l.chargePower, 0);
    return { pv: s.pvPower, grid: s.grid.power, battery: s.battery.power, soc: s.battery.soc, car: cars, home: s.homePower + all };
};
const things = ["site:demo:site", "battery:demo:basement", "loadpoint:demo:carport", "loadpoint:demo:garage", "heating:demo:heat-pump"].map((t) => `evcc:${t}`);
const known = async () => [...(await json("inbox")).map((t) => t.thingUID), ...(await json("things")).map((t) => t.UID)];
await until("discovery", 60, async () => { const k = await known(); return things.every((t) => k.includes(t)); });
for (const t of things) await fetch(`${base}/rest/inbox/${t}/approve`, { method: "POST", headers, body: t });
await until("values", 60, async () => (await json("solarenergydashboard/live")).values.battery !== undefined);

const sum = { pv: 0, import: 0, export: 0, charge: 0, discharge: 0, home: 0 }, seen = new Set();
let compared = 0, matched = 0, last = null;
const before = (await json("solarenergydashboard/day")).energy ?? {};
for (const end = Date.now() + Number(minutes) * 60000; Date.now() < end; await pause(3)) {
    const a = await state(), live = (await json("solarenergydashboard/live")).values, b = await state(), now = Date.now();
    if (last) {
        const h = (now - last) / 3.6e9;
        sum.pv += b.pv * h; sum.home += b.home * h;
        sum.import += Math.max(0, b.grid) * h; sum.export += Math.max(0, -b.grid) * h;
        sum.charge += Math.max(0, -b.battery) * h; sum.discharge += Math.max(0, b.battery) * h;
    }
    last = now;
    for (const k of ["grid", "battery"]) if (Math.abs(b[k]) > 50) seen.add(`${k}${b[k] > 0 ? "+" : "-"}`);
    if (JSON.stringify(a) !== JSON.stringify(b)) continue; // evcc moved on meanwhile
    compared++;
    if (Object.keys(a).every((k) => Math.abs((live[k] ?? NaN) - a[k]) < (k === "soc" ? 0.5 : 2))) matched++;
    else console.log("differs:", JSON.stringify({ evcc: a, addon: live }));
}
console.log(`live: ${matched} of ${compared} readings equal; directions seen: ${[...seen].sort().join(" ")}`);
await pause(65); // until rrd4j has stored the last minute
const after = (await json("solarenergydashboard/day")).energy;
assert.ok(after, "energy of today");
const round = (o) => Object.fromEntries(Object.keys(sum).map((k) => [k, Math.round((o[k] || 0) * 1000) / 1000]));
console.log("evcc  ", JSON.stringify(round(sum)));
console.log("add-on", JSON.stringify(round(Object.fromEntries(Object.keys(sum).map((k) => [k, after[k] - (before[k] || 0)])))), "estimated:", after.estimated?.join());
assert.ok(compared > 5 && matched / compared > 0.8, "live values");
for (const k of ["pv", "home", "discharge"]) {
    const got = after[k] - (before[k] || 0);
    assert.ok(Math.abs(got - sum[k]) < 0.03 + sum[k] * 0.35, `${k}: ${got}, evcc says ${sum[k]}`); // two decimals and whole minutes
}
console.log("evcc demo: ok");
