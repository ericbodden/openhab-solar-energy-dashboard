// Phone in landscape: the flat arrangement, opened directly and in web frames of the main UI, and turning the phone without loading again.
// node phone.mjs <base> <folder> [query, for example demo=1]   needs the page "solar" from pages.mjs unless a query is given
import assert from "node:assert/strict";
import { mkdirSync } from "node:fs";
import { createRequire } from "node:module";
import { signedInPage } from "./signin.mjs";
const { chromium } = createRequire(import.meta.url)("playwright");
const [base, folder, extra = ""] = process.argv.slice(2);
mkdirSync(folder, { recursive: true });
const VIEWS = { live: ["view=live", "#house", "#figures"], day: ["period=day", "#chart", "#legend"], month: ["period=month", "#bars", "#legend"], total: ["period=total", "#bars", "#legend"] };
const PHONES = [[640, 360], [667, 375], [740, 360], [844, 390], [915, 412], [740, 300], [844, 330]];
const LONG = [[667, 320], [588, 320]]; // even smaller: may be scrolled, but nothing may be cut off
const browser = await chromium.launch(), problems = [];
const options = { locale: "en-US", timezoneId: "Europe/Berlin", reducedMotion: "reduce" };

const measure = (frame, main, side) => frame.evaluate(([a, b]) => {
    const box = (e) => e.getBoundingClientRect(), all = (s) => [...document.querySelectorAll(s)].filter((e) => box(e).width), out = [];
    const name = (e) => `${e.id || e.className || e.tagName} "${e.textContent.trim().slice(0, 24)}"`;
    const sum = document.querySelector("#legend button:disabled .extra"), was = sum?.textContent;
    if (sum) sum.textContent = was.replace(/\d+/, "100"); // the longest it can get
    all("#legend button, .figure, .card, [role=tablist], .options, #head, #topbar").forEach((c) => c.querySelectorAll("*").forEach((e) => {
        if (e.closest("svg")) return;
        const range = document.createRange(); // the text itself, as a block is never wider than its tile
        range.selectNodeContents(e);
        if (Math.max(box(e).width && box(e).right, range.getBoundingClientRect().right) > box(c).right + 1) out.push(`${name(e)} sticks out of ${name(c)}`);
    }));
    all("svg text").forEach((e) => { const r = box(e), s = box(e.closest("svg")); if (r.left < s.left - 1 || r.right > s.right + 1 || r.top < s.top - 2 || r.bottom > s.bottom + 2) out.push(`${name(e)} is cut off`); });
    const buttons = all("button:not(:disabled)");
    buttons.forEach((e) => { if (box(e).height < 39.5 || box(e).width < 39.5) out.push(`${name(e)} is only ${Math.round(box(e).width)}x${Math.round(box(e).height)}`); });
    const parts = [...all("#topbar, #periods, #head, #legend button, .figure, .options, .card, #message")];
    parts.forEach((x, i) => parts.slice(i + 1).forEach((y) => {
        const p = box(x), q = box(y);
        if (Math.min(p.right, q.right) - Math.max(p.left, q.left) > 1 && Math.min(p.bottom, q.bottom) - Math.max(p.top, q.top) > 1) out.push(`${name(x)} covers ${name(y)}`);
    }));
    const text = Math.min(...all("svg text, #legend *, .figure *").filter((e) => e.textContent.trim() && !e.children.length).map((e) =>
        parseFloat(getComputedStyle(e).fontSize) * (e.closest("svg") ? e.getScreenCTM().a : 1)));
    if (sum) sum.textContent = was;
    return {
        layout: document.documentElement.dataset.layout, main: box(document.querySelector(a)).toJSON(), side: box(document.querySelector(b)).toJSON(), out, text,
        bottom: Math.max(...parts.map((e) => box(e).bottom + scrollY)), height: document.documentElement.scrollHeight, wide: document.documentElement.scrollWidth > innerWidth
    };
}, [main, side]);

/** room: height that can be seen of the page */
const check = async (frame, at, [, main, side], room, mayScroll = false) => {
    const m = await measure(frame, main, side);
    if (m.layout !== "flat") problems.push(`${at}: arrangement is ${m.layout}`);
    if (m.side.left < m.main.right) problems.push(`${at}: values are not beside the picture`);
    if (m.wide || (!mayScroll && m.bottom > room + 0.5)) problems.push(`${at}: has to be scrolled, ${Math.round(m.bottom)} of ${room} px`);
    if (m.main.height < (mayScroll ? 165 : 180)) problems.push(`${at}: picture only ${Math.round(m.main.height)} px high`);
    if (m.text < 10) problems.push(`${at}: text only ${m.text.toFixed(1)} px`);
    m.out.forEach((o) => problems.push(`${at}: ${o}`));
};
const ready = async (frame, main) => { await frame.waitForSelector(`${main}:not(.loading) svg`, { timeout: 20000 }); };
const languages = [["de", "light"], ["en", "dark"]];
const resize = async (page, width, height) => { await page.setViewportSize({ width, height }); await page.waitForTimeout(200); };

const direct = async (name, view) => {
    const [query, main, side] = view, page = await browser.newPage({ ...options, viewport: { width: 390, height: 844 } });
    page.on("pageerror", (e) => problems.push(`${name}: ${e.message}`));
    for (const [lang, theme] of languages) {
        await resize(page, 390, 844);
        await page.goto(`${base}/solarenergydashboard/index.html?${query}&lang=${lang}&theme=${theme}&${extra}`);
        await ready(page, main);
        await page.waitForTimeout(400);
        const upright = await page.screenshot();
        for (const [width, height] of [...PHONES, ...LONG]) {
            await resize(page, width, height);
            await check(page, `${name} ${lang} ${width}x${height}`, view, height, height === 320);
            await page.screenshot({ path: `${folder}/phone-${name}-${lang}-${width}x${height}.png` });
        }
        await resize(page, 390, 844);
        const m = await measure(page, main, side);
        if (m.layout || m.side.top < m.main.bottom) problems.push(`${name} ${lang}: not upright again after turning back`);
        // with openHAB a new value may have arrived meanwhile
        if (extra && !upright.equals(await page.screenshot())) problems.push(`${name} ${lang}: looks different after turning back`);
    }
    await page.close();
};

// In a frame that is as high as the window, and in one with a fixed height that is much higher than the phone
const embedded = async (name, view, height) => {
    const page = await browser.newPage({ ...options, viewport: { width: 390, height: 844 } }), [query, main] = view;
    page.on("pageerror", (e) => problems.push(`${name} in a frame: ${e.message}`));
    for (const [lang, theme] of languages) {
        await resize(page, 390, 844);
        await page.goto(`${base}/solarenergydashboard/tile.svg`);
        await page.goto(`${base}/solarenergydashboard/i18n/en.json`);
        await page.evaluate(([src, h]) => {
            document.body.style.margin = "0";
            document.body.innerHTML = `<iframe src="${src}" style="display:block;border:0;width:100%;height:${h}"></iframe>`;
        }, [`/solarenergydashboard/index.html?${query}&lang=${lang}&theme=${theme}&${extra}`, height]);
        await page.waitForSelector("iframe");
        const frame = page.frames()[1];
        await ready(frame, main);
        for (const [w, h] of PHONES) {
            await resize(page, w, h);
            await check(frame, `${name} ${lang} ${w}x${h} in a frame of ${height}`, view, h);
            if (w === 844) await page.screenshot({ path: `${folder}/phone-frame-${name}-${lang}-${w}x${h}-${height}.png` });
        }
        await resize(page, 390, 844);
        if (await frame.evaluate(() => document.documentElement.dataset.layout)) problems.push(`${name} ${lang} in a frame of ${height}: not upright again after turning back`);
    }
    await page.close();
};

/** The page from the README in the real main UI, on a phone with a notch */
const mainUi = async () => {
    const page = await signedInPage(browser, base, { ...options, viewport: { width: 390, height: 844 } });
    const devtools = await page.context().newCDPSession(page);
    await page.goto(`${base}/page/solar`);
    await page.waitForSelector("iframe");
    const frame = await (await page.$("iframe")).contentFrame();
    await ready(frame, "#house");
    for (const [width, height, inset] of [[640, 360, 0], [667, 375, 0], [844, 390, 47], [740, 300, 0]]) {
        await devtools.send("Emulation.setSafeAreaInsetsOverride", { insets: inset ? { left: inset, right: inset, bottom: 21 } : {} });
        await resize(page, width, height);
        const top = await page.evaluate(() => document.querySelector("iframe").getBoundingClientRect().top);
        for (const name of ["live", "day"]) {
            await frame.click(`#views [data-value=${name === "live" ? "live" : "history"}]`);
            await ready(frame, VIEWS[name][1]);
            await page.waitForTimeout(300);
            await page.screenshot({ path: `${folder}/phone-mainui-${name}-${width}x${height}.png` });
            await check(frame, `${name} ${width}x${height} in the main UI`, VIEWS[name], height - top);
            const edges = await page.evaluate(() => { const f = document.querySelector("iframe"), l = f.getBoundingClientRect().left, d = f.contentDocument, r = (s) => d.querySelector(s).getBoundingClientRect(); return [l + r(".card").left, l + r("#topbar").right]; });
            if (edges[0] < inset || edges[0] > inset + 40 || width - edges[1] > inset + 40) problems.push(`main UI ${width}x${height}: page from ${edges[0]} to ${edges[1]} px`);
            console.log(`main UI ${name} ${width}x${height}: frame starts at ${top} px, page from ${edges[0]} to ${edges[1]} px`);
        }
    }
    await devtools.send("Emulation.setSafeAreaInsetsOverride", { insets: {} });
    await resize(page, 390, 844);
    if (await frame.evaluate(() => document.documentElement.dataset.layout)) problems.push("main UI: not upright again after turning back");
};

/** The notch, when the page is opened directly */
const notch = async () => {
    const page = await browser.newPage({ ...options, viewport: { width: 844, height: 390 } });
    await (await page.context().newCDPSession(page)).send("Emulation.setSafeAreaInsetsOverride", { insets: { left: 47, right: 47, bottom: 21 } });
    await page.goto(`${base}/solarenergydashboard/index.html?period=day&${extra}`);
    await ready(page, "#chart");
    await check(page, "notch", VIEWS.day, 390 - 21);
    const [left, right] = await page.evaluate(() => [document.querySelector("#history .card").getBoundingClientRect().left, document.querySelector("#topbar").getBoundingClientRect().right]);
    if (left < 47 || right > 844 - 47) problems.push(`notch: page from ${left} to ${right} px`);
    await page.close();
};

const jobs = [notch, ...Object.entries(VIEWS).flatMap(([name, view]) => [() => direct(name, view), ...(name === "total" ? [] : ["100vh", "900px"].map((h) => () => embedded(name, view, h)))])];
if (!extra) jobs.push(mainUi);
await Promise.all(Array.from({ length: 4 }, async () => { for (let job; (job = jobs.shift());) await job(); }));
await browser.close();
assert.deepEqual([...new Set(problems)], []);
console.log("phone: ok");
