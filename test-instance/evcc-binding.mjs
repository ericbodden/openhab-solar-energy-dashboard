// The real evcc binding against fake-evcc.mjs: approves the discovered things and checks signs and home. node evcc-binding.mjs <base>
import assert from "node:assert/strict";
const [base] = process.argv.slice(2);
const headers = { Authorization: `Basic ${Buffer.from("admin:admin").toString("base64")}`, "Content-Type": "text/plain" };
const until = async (what, seconds, check) => {
    for (let i = 0; i < seconds; i++) { const r = await check().catch(() => null); if (r) return r; await new Promise((f) => setTimeout(f, 1000)); }
    throw new Error(`timeout: ${what}`);
};
const json = async (path) => (await fetch(`${base}/rest/${path}`, { headers })).json();
const things = ["evcc:site:demo:site", "evcc:loadpoint:demo:garage"];
await until("discovery", 60, async () => { const found = (await json("inbox")).map((t) => t.thingUID); return things.every((t) => found.includes(t)); });
for (const t of things) assert.ok((await fetch(`${base}/rest/inbox/${t}/approve`, { method: "POST", headers, body: t })).ok, t);
const live = await until("values", 60, async () => { const l = await json("solarenergydashboard/live"); return l.values.car && l.values.home ? l : null; });
console.log(JSON.stringify(live.values));
assert.deepEqual({ ...live.values }, { pv: 10000, home: 7500, grid: -1500, battery: -1000, soc: 55, car: 6000 });
console.log("evcc binding: ok");
