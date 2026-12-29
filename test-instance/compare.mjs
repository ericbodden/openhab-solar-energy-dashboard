// Compares /rest/solarenergydashboard/days with the true energy of the simulation. node compare.mjs <base> <truth.json> [max kWh off per day] [max % off in total]
import { readFileSync } from "node:fs";
const [base, file, limit = "0.35", percent = "3"] = process.argv.slice(2);
const truth = JSON.parse(readFileSync(file, "utf8"));
const auth = { Authorization: `Basic ${Buffer.from("admin:admin").toString("base64")}` };
const get = async () => (await fetch(`${base}/rest/solarenergydashboard/days`, { headers: auth })).json();
let answer = await get();
for (const t0 = Date.now(); Date.now() - t0 < 100_000 && (answer.pending || Object.keys(answer.days).length < Object.keys(truth).length - 1);) {
    await new Promise((r) => setTimeout(r, 2000));
    answer = await get();
}
const days = Object.keys(truth).filter((d) => d < answer.today), bad = [];
const sum = { truth: {}, addon: {} };
days.forEach((d) => {
    const got = answer.days[d];
    Object.entries(truth[d]).forEach(([k, v]) => {
        sum.truth[k] = (sum.truth[k] || 0) + v;
        sum.addon[k] = (sum.addon[k] || 0) + (got?.[k] || 0);
        if (!got || Math.abs(got[k] - v) > Number(limit)) bad.push(`${d} ${k}: ${v} -> ${got?.[k]}${got?.estimated ? " (estimated)" : ""}`);
    });
});
const round = (o) => Object.fromEntries(Object.entries(o).map(([k, v]) => [k, Math.round(v)]));
console.log(`${Object.keys(answer.days).length} days, ${days.length} expected, ${Object.values(answer.days).filter((d) => d.estimated).length} estimated, pending ${answer.pending}`);
console.log("truth ", JSON.stringify(round(sum.truth)));
console.log("add-on", JSON.stringify(round(sum.addon)));
console.log(`${bad.length} values off by more than ${limit} kWh`);
bad.slice(0, 25).forEach((b) => console.log(" ", b));
const wrong = Object.keys(sum.truth).filter((k) => Math.abs(sum.addon[k] - sum.truth[k]) > Math.max(2, (sum.truth[k] * Number(percent)) / 100));
if (wrong.length || Object.keys(answer.days).length < days.length) {
    console.log(`FAILED: ${wrong.join(", ") || "days missing"}`);
    process.exitCode = 1;
}
