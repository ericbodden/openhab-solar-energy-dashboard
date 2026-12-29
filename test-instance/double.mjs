// Scenario double: of two items at one channel the one with a history is used. node double.mjs <base>
import assert from "node:assert/strict";
const [base] = process.argv.slice(2);
const { roles } = await (await fetch(`${base}/rest/solarenergydashboard/info`)).json();
const role = (n) => roles.find((r) => r.role === n);
assert.deepEqual([role("pv").items, role("pv").others], [["Dach_Ost_West"], ["A_Solar"]]);
assert.deepEqual([role("pvTotal").items, role("pvTotal").others], [["Z_pv"], ["A_Total"]]);
console.log("double: ok");
