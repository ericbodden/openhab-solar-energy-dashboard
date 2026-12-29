// The add-on with the real binding and a real evcc in demo mode (docker run -p 7070:7070 evcc/evcc:0.321.1 evcc --demo).
// Compares power and signs with the API of evcc, and the energy of the day with what evcc delivered while rrd4j was recording.
// The battery of the demo may become empty during the test, so values from before the first record must not count.
// node evcc-demo.mjs <openHAB> <evcc> [minutes]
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
const samples = []; // everything evcc delivers, from before the first value in openHAB on
let sampling = true;
const sampler = (async () => { while (sampling) { const s = await state().catch(() => null); if (s) samples.push({ t: Date.now(), ...s }); await pause(2); } })();
const things = ["site:demo:site", "battery:demo:basement", "loadpoint:demo:carport", "loadpoint:demo:garage", "heating:demo:heat-pump"].map((t) => `evcc:${t}`);
const known = async () => [...(await json("inbox")).map((t) => t.thingUID), ...(await json("things")).map((t) => t.UID)];
await until("discovery", 60, async () => { const k = await known(); return things.every((t) => k.includes(t)); });
for (const t of things) await fetch(`${base}/rest/inbox/${t}/approve`, { method: "POST", headers, body: t });
await until("values", 60, async () => (await json("solarenergydashboard/live")).values.battery !== undefined);

const seen = new Set();
let compared = 0, matched = 0;
for (const end = Date.now() + Number(minutes) * 60000; Date.now() < end; await pause(3)) {
    const a = await state(), live = (await json("solarenergydashboard/live")).values, b = await state();
    for (const k of ["grid", "battery"]) if (Math.abs(b[k]) > 50) seen.add(`${k}${b[k] > 0 ? "+" : "-"}`);
    if (JSON.stringify(a) !== JSON.stringify(b)) continue; // evcc moved on meanwhile
    compared++;
    if (Object.keys(a).every((k) => Math.abs((live[k] ?? NaN) - a[k]) < (k === "soc" ? 0.5 : 2))) matched++;
    else console.log("differs:", JSON.stringify({ evcc: a, addon: live }));
}
console.log(`live: ${matched} of ${compared} readings equal; directions seen: ${[...seen].sort().join(" ")}`);
assert.ok(compared > 5 && matched / compared > 0.8, "live values");

// Every record of rrd4j has the value of its minute; the energy is the integral between the first and the last one.
const FLOWS = { pv: (s) => s.pv, import: (s) => Math.max(0, s.grid), export: (s) => Math.max(0, -s.grid), charge: (s) => Math.max(0, -s.battery), discharge: (s) => Math.max(0, s.battery), home: (s) => s.home };
const ITEM = { pv: "d1", import: "d2", export: "d2", charge: "d4", discharge: "d4" }; // home needs all of them
/** Times of the records of each item; they need not begin in the same minute */
const recorded = async () => {
    const times = Object.fromEntries(await Promise.all(["d1", "d2", "d4"].map(async (i) => [i, ((await json(`persistence/items/${i}`)).data ?? []).map((p) => p.time)])));
    return { ...times, all: times.d1.filter((t) => Object.values(times).every((l) => l.includes(t))) };
};
await until("records of rrd4j", 240, async () => (await recorded()).all.length >= 3);
await pause(65); // the energy of today is computed once a minute
const after = (await json("solarenergydashboard/day")).energy, times = await recorded();
sampling = false;
await sampler;
assert.ok(after, "energy of today");
/** Lowest and highest value of evcc around a record, as it may have changed in the seconds between evcc, openHAB and rrd4j */
const around = (time, f) => { const v = samples.filter((s) => s.t > time - 15000 && s.t < time + 5000).map(f); return [Math.min(...v), Math.max(...v)]; };
const energy = (list, f, i) => list.slice(1).reduce((sum, t, k) => sum + (around(list[k], f)[i] + around(t, f)[i]) / 2 * (t - list[k]) / 3.6e9, 0);
const clock = (t) => new Date(t).toISOString().slice(11, 19);
for (const [item, list] of Object.entries(times)) console.log(`recorded ${item}: ${list.length} values, ${clock(list[0])} to ${clock(list.at(-1))}`);
for (const [name, f] of Object.entries(FLOWS)) {
    // the last records may be younger than the answer of the add-on
    const list = times[ITEM[name] ?? "all"], ranges = [list, list.slice(0, -1), list.slice(0, -2)].map((l) => [energy(l, f, 0), energy(l, f, 1)]);
    console.log(`${name}: ${after[name]} kWh, evcc ${ranges.map((r) => r.map((v) => v.toFixed(3)).join(" to ")).join(" or ")}`);
    assert.ok(!after.unknown?.includes(name), `${name} is unknown`);
    assert.ok(ranges.some(([a, b]) => after[name] > a - 0.02 - a * 0.05 && after[name] < b + 0.02 + b * 0.05), `${name}: ${after[name]}`); // two decimals
}
console.log("evcc demo: ok");
