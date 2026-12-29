// The page inside a dark main UI (same address), with a way back, and a browser in another time zone. node embed.mjs <base> <folder>
import assert from "node:assert/strict";
import { createRequire } from "node:module";
const { chromium } = createRequire(import.meta.url)("playwright");
const [base, folder] = process.argv.slice(2);
const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 400, height: 900 }, locale: "de-DE", timezoneId: "America/Los_Angeles", colorScheme: "light", reducedMotion: "reduce" });
page.on("pageerror", (e) => console.log(e.message));
await page.goto(`${base}/solarenergydashboard/tile.svg`);
await page.goto(`${base}/solarenergydashboard/i18n/en.json`);
await page.evaluate(() => {
    document.documentElement.className = "dark";
    document.body.innerHTML = '<iframe src="/solarenergydashboard/index.html?view=history&date=2026-10-25" style="position:fixed;inset:0;border:0;width:100%;height:100%"></iframe>';
});
await page.waitForTimeout(2500);
const frame = page.frames()[1];
assert.equal(await frame.evaluate(() => document.documentElement.dataset.theme), "dark");
await frame.waitForSelector("#chart:not(.loading) svg", { timeout: 20000 });
assert.ok(await frame.isVisible("#close"));
assert.equal(await frame.evaluate(() => document.getElementById("date").textContent), "25. Oktober 2026");
const box = await frame.locator("#chart").boundingBox();
const at = [];
for (const share of [0, 0.5, 1]) { await page.mouse.click(box.x + 38 + (box.width - 54) * share, box.y + 100); at.push(await frame.textContent("#reading")); }
console.log("read at 0, 50, 100 %:", at.join(" | "));
assert.match(at[0], /^00:/);
await page.screenshot({ path: `${folder}/embedded.png` });
await page.evaluate(() => { document.documentElement.className = ""; });
await page.waitForTimeout(200);
assert.equal(await frame.evaluate(() => document.documentElement.dataset.theme), "light");
await browser.close();
console.log("embedded: ok");
