// The page and the card from the README in the main UI. node pages.mjs <base> <folder>
import assert from "node:assert/strict";
import { mkdirSync } from "node:fs";
import { createRequire } from "node:module";
import { signedInPage } from "./signin.mjs";
const { chromium } = createRequire(import.meta.url)("playwright");
const [base, folder] = process.argv.slice(2);
mkdirSync(folder, { recursive: true });
const headers = { Authorization: `Basic ${Buffer.from("admin:admin").toString("base64")}`, "Content-Type": "application/json" };
const layout = (uid, config, component) => ({
    uid, component: "oh-layout-page", config, tags: [], props: {},
    slots: { default: [{ component: "oh-block", config: {}, slots: { default: [{ component: "oh-grid-row", config: {}, slots: { default: [{ component: "oh-grid-col", config: {}, slots: { default: [component] } }] } }] } }], masonry: [], grid: [], canvas: [] }
});
const pages = [
    layout("solar", { label: "Solar", sidebar: true, hideNavbar: true }, { component: "oh-webframe-card", config: { src: "/solarenergydashboard/index.html", height: 900, noBorder: true, noShadow: true } }),
    layout("cards", { label: "Cards", sidebar: true }, { component: "oh-label-card", config: { label: "Solar", icon: "f7:sun_max", action: "url", actionUrl: "/solarenergydashboard/index.html", actionUrlSameWindow: true } })
];
for (const p of pages) {
    await fetch(`${base}/rest/ui/components/ui:page/${p.uid}`, { method: "DELETE", headers });
    const r = await fetch(`${base}/rest/ui/components/ui:page`, { method: "POST", headers, body: JSON.stringify(p) });
    assert.ok(r.ok, `${p.uid}: ${r.status}`);
}
const browser = await chromium.launch();
const page = await signedInPage(browser, base, { viewport: { width: 400, height: 850 }, locale: "en-US", reducedMotion: "reduce" });
await page.goto(`${base}/page/solar`);
await page.waitForTimeout(4000);
await page.screenshot({ path: `${folder}/page.png` });
const frame = page.frames().find((f) => f.url().includes("/solarenergydashboard/"));
assert.ok(frame, "dashboard in a frame");
assert.ok(await frame.isVisible("#house svg"));
await page.goto(`${base}/page/cards`);
await page.waitForTimeout(3000);
await page.screenshot({ path: `${folder}/card.png` });
await page.locator(".card:not(.app-card)").filter({ hasText: "Solar" }).first().click();
await page.waitForURL(/solarenergydashboard\/index\.html/, { timeout: 5000 });
await browser.close();
console.log("pages: ok");
