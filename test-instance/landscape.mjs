// Tablet in landscape: picture or chart beside the values, everything visible without scrolling; turning it rearranges the page.
// node landscape.mjs <base> <folder> [query, for example demo=1]
import assert from "node:assert/strict";
import { mkdirSync } from "node:fs";
import { createRequire } from "node:module";
const { chromium } = createRequire(import.meta.url)("playwright");
const [base, folder, extra = ""] = process.argv.slice(2);
mkdirSync(folder, { recursive: true });
const VIEWS = { live: ["view=live", "#house", "#figures"], day: ["period=day", "#chart", "#legend"], month: ["period=month", "#bars", "#legend"], total: ["period=total", "#bars", "#legend"] };
const TABLETS = [[1280, 800], [1180, 820], [1024, 768], [1024, 600]];
const browser = await chromium.launch(), problems = [];

const measure = (page, main, side) => page.evaluate(([a, b]) => {
    const box = (s) => document.querySelector(s).getBoundingClientRect().toJSON(), out = [];
    // nothing may stick out of its tile or card
    document.querySelectorAll("#legend button, .figure, .card, [role=tablist], .options, #head").forEach((c) => {
        const r = c.getBoundingClientRect();
        if (r.width) c.querySelectorAll("*").forEach((e) => { const q = e.getBoundingClientRect(); if (q.width && !e.closest("svg") && q.right > r.right + 1) out.push(`${e.className || e.tagName} "${e.textContent.trim().slice(0, 20)}" sticks out of ${c.id || c.className || c.textContent.trim().slice(0, 15)}`); });
    });
    return { main: box(a), side: box(b), out, scrolls: document.documentElement.scrollHeight > innerHeight + 1 || document.documentElement.scrollWidth > innerWidth };
}, [main, side]);

await Promise.all(Object.entries(VIEWS).map(async ([name, [query, main, side]]) => {
    const page = await browser.newPage({ viewport: { width: 1280, height: 800 }, locale: "en-US", timezoneId: "Europe/Berlin", reducedMotion: "reduce" });
    page.on("pageerror", (e) => problems.push(`${name}: ${e.message}`));
    for (const lang of ["de", "en"]) {
        await page.setViewportSize({ width: 1280, height: 800 });
        await page.goto(`${base}/solarenergydashboard/index.html?${query}&lang=${lang}&theme=${lang === "de" ? "light" : "dark"}&${extra}`);
        await page.waitForSelector(`${main} svg`, { timeout: 20000 });
        await page.waitForTimeout(600);
        for (const [width, height] of TABLETS) {
            await page.setViewportSize({ width, height });
            await page.waitForTimeout(250);
            const m = await measure(page, main, side), at = `${name} ${lang} ${width}x${height}`;
            if (m.side.left < m.main.right) problems.push(`${at}: values are not beside the picture`);
            if (m.scrolls) problems.push(`${at}: has to be scrolled`);
            if (m.main.height < 180) problems.push(`${at}: picture only ${Math.round(m.main.height)} px high`);
            m.out.forEach((o) => problems.push(`${at}: ${o}`));
            await page.screenshot({ path: `${folder}/landscape-${name}-${lang}-${width}x${height}.png` });
        }
        await page.setViewportSize({ width: 800, height: 1280 }); // turned upright, without loading the page again
        await page.waitForTimeout(250);
        const m = await measure(page, main, side);
        if (m.side.top < m.main.bottom) problems.push(`${name} ${lang} upright: values are not below the picture`);
        m.out.forEach((o) => problems.push(`${name} ${lang} upright: ${o}`));
    }
}));
await browser.close();
assert.deepEqual(problems, []);
console.log("landscape: ok");
