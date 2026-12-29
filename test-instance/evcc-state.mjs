// A recorded state of the public evcc demo through fake-evcc.mjs and the real binding, scenario evcc-demo. node evcc-state.mjs <openHAB> <state.json>
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
const [base, file] = process.argv.slice(2);
const s = JSON.parse(readFileSync(file, "utf8"));
const power = (heating) => s.loadpoints.filter((l) => l.chargerFeatureHeating === heating).reduce((a, l) => a + l.chargePower, 0);
const headers = { Authorization: `Basic ${Buffer.from("admin:admin").toString("base64")}`, "Content-Type": "text/plain" };
const json = async (path) => (await fetch(`${base}/rest/${path}`, { headers })).json();
const until = async (what, check) => {
    for (let i = 0; i < 60; i++) { const r = await check().catch(() => null); if (r) return r; await new Promise((f) => setTimeout(f, 1000)); }
    throw new Error(`timeout: ${what}`);
};
const things = ["site:demo:site", "battery:demo:basement", "loadpoint:demo:carport", "loadpoint:demo:garage", "heating:demo:heat-pump"].map((t) => `evcc:${t}`);
await until("discovery", async () => { const k = (await json("inbox")).map((t) => t.thingUID); return things.every((t) => k.includes(t)); });
for (const t of things) assert.ok((await fetch(`${base}/rest/inbox/${t}/approve`, { method: "POST", headers, body: t })).ok, t);
const v = (await until("values", async () => { const l = await json("solarenergydashboard/live"); return l.values.car && l.values.battery !== undefined && l.values.home ? l : null; })).values;
console.log("add-on", JSON.stringify(v), "heat pump", power(true));
const near = (a, b, what) => assert.ok(Math.abs(a - b) < 2, `${what}: ${a}, expected ${b}`);
near(v.grid, s.grid.power, "grid"); near(v.battery, s.battery.power, "battery"); near(v.pv, s.pvPower, "solar");
near(v.home, s.homePower + power(false) + power(true), "home"); // evcc leaves charge points and heat pumps out of its home power
near(v.car, power(false), "car without heat pump"); near(v.soc, s.battery.soc, "state of charge");
console.log("evcc state: ok");
