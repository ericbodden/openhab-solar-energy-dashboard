// View "Now": a drawn section through a house, pulses run along the lines in the direction of the flow.
import { flows } from "./data.js";
import { kwh, num, t } from "./i18n.js";

// Lines to the node in the house; direction of the path = positive direction (source delivers, home consumes)
const LINES = {
    pv: "M220,103V140Q220,152 208,152H184Q172,152 172,168",
    battery: "M118,198V180Q118,168 130,168H172",
    grid: "M324,238V262Q324,272 314,272H182Q172,272 172,262V168",
    home: "M172,168H228Q240,168 240,180V188"
};
const LENGTH = { pv: 105, battery: 80, grid: 285, home: 85 };

const module = (x) => { const y = 62 + (x - 150) * 0.514; return `<path d="M${x},${y - 12}l32,16.4l-3.2,6.2l-32,-16.4z"/>`; };
const SPOTS = { // spots of dirt per module: [x, y, radius]
    166: [[5, 0, 1.3], [8, 3, 0.8], [25, 11, 1.7]],
    202: [[12, 4, 0.8], [18, 7.5, 1.8], [22, 8.5, 1], [29, 12.5, 0.7]],
    238: [[3, 0, 0.9], [15, 5, 1.1], [27, 11.5, 1.4]]
};
const dirt = (x) => { const y = 62 + (x - 150) * 0.514; return module(x) + SPOTS[x].map(([a, b, r]) => `<circle cx="${x + a}" cy="${(y - 6 + b).toFixed(1)}" r="${r}"/>`).join(""); };
const house = () => `<svg viewBox="0 0 360 290" aria-hidden="true">
<g class="sun"><circle cx="48" cy="46" r="13"/><path d="M48,24v-7M48,75v-7M26,46h-7M77,46h-7M32.4,30.4l-5,-5M68.6,66.6l-5,-5M32.4,61.6l-5,5M68.6,25.4l-5,5"/></g>
<g class="moon"><path d="M54,33a15,15 0 1 0 9,22a12,12 0 0 1 -9,-22z"/><circle cx="92" cy="28" r="1.3"/><circle cx="24" cy="86" r="1.1"/><circle cx="118" cy="52" r="1"/></g>
<path class="cloud" d="M34,76h46a11,11 0 0 0 1,-22a16,16 0 0 0 -30,-6a14,14 0 0 0 -17,28z"/>
<path class="wall" d="M84,125L150,62L276,127V250H84Z"/>
<path class="room" d="M92,131L150,76L268,137V242H92Z"/>
<path class="glow" d="M228,202L198,242H268V226L252,202Z"/>
<path class="roof" d="M70,138L150,62L292,135"/>
<g class="modules">${module(166)}${module(202)}${module(238)}</g>
<g class="dirt">${dirt(166)}${dirt(202)}${dirt(238)}</g>
<path class="snow" d="M68,130L150,53L294,127"/><path class="snow floor2" d="M8,248H82M278,248H352"/>
<path class="floor" d="M8,250H352"/>
<g class="mast"><path d="M324,250V188M308,196H340M312,208H336"/><path d="M340,196Q350,204 360,202M336,208Q348,216 360,214"/></g>
${Object.entries(LINES).map(([n, d]) => `<path class="line" id="way-${n}" d="${d}"/>`).join("")}
<g class="pulses">${Object.keys(LINES).map((n) => `<g data-p="${n}"></g>`).join("")}</g>
<path class="lamp" d="M228,202a12,12 0 0 1 24,0z"/>
<g class="storage"><rect class="store" x="102" y="198" width="32" height="44" rx="5"/><rect class="level" x="105" width="26" rx="2.5"/></g>
<circle class="node" cx="172" cy="168" r="8"/>
<g text-anchor="start"><text class="n" x="236" y="42">${t("pv")}</text><text class="w" data-w="pv" x="236" y="64"></text><text class="k" data-k="clean" x="236" y="80"></text>
</g><g class="storage texts" text-anchor="start"><text class="n" x="4" y="196">${t("battery")}</text><text class="w" data-w="battery" x="4" y="218"></text><text class="k" data-k="battery" x="4" y="235"></text><text class="k" data-k="way" x="4" y="250"></text></g>
<g text-anchor="middle"><text class="n" x="324" y="138">${t("grid")}</text><text class="w" data-w="grid" x="324" y="160"></text><text class="k" data-k="grid" x="324" y="176"></text>
<text class="n" x="234" y="219">${t("home")}</text><text class="w" data-w="home" x="234" y="238"></text></g></svg>`;

/** Pulses of a line: more power = more and faster pulses */
export const pulse = (n, kw, time = 0, old = null) => {
    const p = Math.abs(kw || 0);
    if (p < 0.01) return { html: "" };
    const speed = 17 + 23 * Math.min(1, Math.sqrt(p / 6)), duration = Number((LENGTH[n] / speed).toFixed(2)); // rounded as in the SVG, or the phase drifts
    const count = Math.max(1, Math.round((LENGTH[n] / 90) * (1 + Math.min(2, p / 2))));
    // With a new speed continue where the first pulse is right now
    let phase = 0;
    if (old && old.duration) {
        phase = (((time - old.start) / old.duration) % 1 + 1) % 1;
        if (old.back !== kw < 0) phase = 1 - phase;
    }
    const start = time - phase * duration;
    const back = kw < 0 ? ' keyPoints="1;0" keyTimes="0;1" calcMode="linear"' : "";
    const html = Array.from({ length: count }, (_, i) => `<g fill="var(--${n})"><circle r="6.5" opacity=".28"/><circle r="3.2"/><animateMotion dur="${duration.toFixed(2)}s" begin="${(start - (i * duration) / count).toFixed(2)}s" repeatCount="indefinite"${back}><mpath href="#way-${n}"/></animateMotion></g>`).join("");
    return { html, start, duration, back: kw < 0 };
};

const word = (v, plus, minus) => (Math.abs(v || 0) < 0.01 ? "" : v > 0 ? t(plus) : t(minus));

/** Fonts and languages differ in width, but the texts beside the house must not be cut off */
const fit = (text, room) => {
    text.style.fontSize = "";
    const width = text.getComputedTextLength(), size = parseFloat(getComputedStyle(text).fontSize);
    if (width > room) text.style.fontSize = `${((size * room) / width).toFixed(1)}px`;
};

export const drawHouse = (el, w) => {
    if (!el.querySelector("svg")) el.innerHTML = house();
    const f = (s) => el.querySelector(s), calm = matchMedia("(prefers-reduced-motion: reduce)").matches;
    const weather = w.weather || "night";
    f("svg").dataset.weather = weather;
    f("svg").classList.toggle("nobattery", !w.hasBattery);
    f(".glow").style.opacity = Math.min(0.5, 0.12 + (w.home || 0) * 0.08);
    // Veil on the modules: from 98 % downwards, strongest at 88 %; not visible under snow
    const clean = weather.startsWith("snow") ? null : w.cleanliness;
    f(".dirt").style.opacity = clean === null ? 0 : (0.8 * Math.min(1, Math.max(0, (98 - clean) / 10))).toFixed(2);
    f('[data-k="clean"]').textContent = clean === null || Math.round(clean) > 90 ? "" : t("clean", { v: num(clean, 0) });
    const h = 38 * Math.min(1, Math.max(0, (w.soc || 0) / 100));
    f(".level").setAttribute("height", h.toFixed(1));
    f(".level").setAttribute("y", (239 - h).toFixed(1));
    Object.keys(LINES).forEach((n) => {
        f(`[data-w="${n}"]`).textContent = w[n] === null ? "–" : num(Math.abs(w[n]), 2);
        const l = f(`#way-${n}`), active = Math.abs(w[n] || 0) >= 0.01;
        l.style.stroke = active ? `var(--${n})` : "";
        l.style.opacity = active ? 0.5 : "";
    });
    f('[data-k="grid"]').textContent = word(w.grid, "importing", "exporting");
    // On a phone in landscape the house is small, there the text in one line would have to be too small to read
    const level = w.soc === null ? "" : `${num(w.soc, 0)} %`, way = word(w.battery, "discharging", "charging"), flat = document.documentElement.dataset.layout === "flat";
    f('[data-k="battery"]').textContent = flat && level ? level : `${level} ${way}`.trim();
    f('[data-k="way"]').textContent = flat && level ? way : "";
    fit(f('[data-k="grid"]'), 70);
    fit(f('[data-k="battery"]'), 94);
    // Set the pulses anew only for noticeable changes (0.1 kW), so that they keep running calmly
    const rounded = (v) => (Math.abs(v || 0) < 0.01 ? 0 : Math.sign(v) * Math.max(0.1, Math.round(Math.abs(v) * 10) / 10));
    const state = (el.pulses ||= {}), time = f("svg").getCurrentTime();
    Object.keys(LINES).forEach((n) => {
        const kw = calm || (n === "battery" && !w.hasBattery) ? 0 : rounded(w[n]);
        if (state[n] && state[n].kw === kw) return;
        state[n] = { ...pulse(n, kw, time, state[n]), kw };
        f(`[data-p="${n}"]`).innerHTML = state[n].html;
    });
    el.setAttribute("aria-label", flows(w).map((x) => t("flow", { from: t(x.from), to: t(x.to), v: num(x.kw, 2) })).join(", ") || t("flowsNone"));
};

export const sentence = (w) => {
    const home = flows(w).filter((x) => x.to === "home"), all = home.reduce((s, x) => s + x.kw, 0);
    if (!all) return t("noFlow");
    const own = Math.round((1 - home.filter((x) => x.from === "grid").reduce((s, x) => s + x.kw, 0) / all) * 100);
    const text = own >= 99 ? t("allSelf") : own <= 1 ? t("allGrid") : t("partSelf", { v: own });
    return /^snow/.test(w.weather) ? `${text} ${t("snow")}` : text;
};

/** What dirt costs in a year, in steps of 50 kWh, if there is a whole year to compare with */
export const dirtCosts = ({ cleanliness, lastYear }) => {
    const loss = lastYear ? Math.round((lastYear * (100 / Math.max(1, cleanliness) - 1)) / 50) * 50 : 0;
    return loss > 0 ? t("cleanLoss", { v: num(loss, 0) }) : t("cleanNow");
};

/** Bar of a key figure in percent. Above 100 % the full width is the value, split where 100 % was: "2.1 forecast, 3.1 produced" */
export const bar = (share) => {
    const s = Math.max(0, share || 0);
    return s <= 100 ? `<div><i style="width:${s.toFixed(1)}%"></i></div>` : `<div class="split"><i style="width:${(10000 / s).toFixed(1)}%"></i><i class="beyond"></i></div>`;
};

export const keyFigures = (el, w) => {
    const today = w.today, rough = (k) => today?.estimated?.includes(k), home = today?.unknown?.includes("home") ? null : today?.home ?? null, own = home > 0 ? (1 - today.import / home) * 100 : null;
    const row = (color, name, value, share, small) => `<div class="figure" style="--color:var(--${color})"><p><span>${name}</span><b>${value}</b></p>${bar(share)}<small>${small}</small></div>`;
    const b = w.battery || 0;
    const percent = (v) => (v === null ? "–" : `${num(v, 0)} %`);
    const battery = Math.abs(b) < 0.01 ? t("idle") : t(b > 0 ? "dischargingAt" : "chargingAt", { v: num(Math.abs(b), 2) });
    const forecast = w.forecast ? t(today && today.pv > w.forecast ? "forecastBeaten" : "forecast", { v: num(w.forecast) }) : "";
    const used = today && today.pv > 0 ? Math.min(100, Math.max(0, (1 - today.export / today.pv) * 100)) : null;
    el.innerHTML = (w.hasBattery ? row("battery", t("battery"), percent(w.soc), Math.min(100, w.soc), battery) : "")
        + row("pv", t("solarToday"), kwh(today?.pv, rough("pv")), w.forecast ? ((today?.pv || 0) / w.forecast) * 100 : used, forecast || (used === null ? "" : t("selfUsed", { v: num(used, 0) })))
        + row("home", t("homeToday"), kwh(home, rough("home")), own, own === null ? "" : t("selfAndGrid", { v: num(own, 0), g: num(today.import) }))
        + (w.car >= 0.05 ? row("home", t("car"), `${num(w.car, 1)} kW`, w.home > 0 ? Math.min(100, (w.car / w.home) * 100) : 0, w.home > 0 ? t("shareOfHome", { v: num(Math.min(100, (w.car / w.home) * 100), 0) }) : "") : "")
        + (w.cleanliness !== null && Math.round(w.cleanliness) <= 90 ? row("pv", t("cleanliness"), percent(Math.min(100, w.cleanliness)), Math.min(100, w.cleanliness), dirtCosts(w)) : "");
};
