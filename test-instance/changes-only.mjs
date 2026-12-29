// A persistence service that only stores changes (inmemory add-on): yesterday, 0 W solar at night, 2 kW from 10 to 14 h, home 500 W.
// Needs scenario evcc with the inmemory bundle in addons/. node changes-only.mjs <base>
import assert from "node:assert/strict";
const [base] = process.argv.slice(2);
const headers = { Authorization: `Basic ${Buffer.from("admin:admin").toString("base64")}` };
const rest = async (path, o = {}) => { const r = await fetch(`${base}/rest/${path}`, { ...o, headers: { ...headers, ...o.headers } }); if (!r.ok) throw new Error(`${path}: ${r.status} ${await r.text()}`); return r.status === 204 ? null : r.text(); };
await rest("services/org.openhab.solarenergydashboard/config", { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ persistence: "inmemory" }) });
const day = JSON.parse(await rest("solarenergydashboard/day")), H = 3600000, from = day.from - 24 * H;
const put = (item, t, state) => rest(`persistence/items/${item}?serviceId=inmemory&time=${encodeURIComponent(new Date(t).toISOString())}&state=${encodeURIComponent(state)}`, { method: "PUT" });
await put("e1", from - 5 * H, "0 W"); await put("e3", from - 5 * H, "0 W");
for (let m = 0; m < 24 * 60; m += 10) { // the grid meter changes all the time
    const sun = m >= 600 && m < 840 ? 2000 : 0;
    await put("e2", from + m * 60000, `${500 - sun + (m % 20 ? 1 : -1)} W`);
}
await put("e1", from + 10 * H, "2 kW"); await put("e1", from + 14 * H, "0 W");
await put("e6", from - 5 * H, "100 kWh"); await put("e6", from + 12 * H, "104 kWh"); await put("e6", from + 14 * H, "108 kWh"); await put("e6", from + 30 * H, "108.1 kWh");
const date = new Date(from + 12 * H).toISOString().slice(0, 10);
const a = JSON.parse(await rest(`solarenergydashboard/day?date=${date}`));
const at = (role, h) => a.series[role].find(([t]) => t === from + h * H)?.[1];
console.log("points", a.series.pv.length, "energy", JSON.stringify(a.energy));
assert.equal(at("pv", 3), 0);
assert.equal(at("pv", 12), 2000);
assert.ok(Math.abs(at("home", 12) - 500) < 3);
await rest("services/org.openhab.solarenergydashboard/config", { method: "DELETE" });
console.log("changes only: ok");
