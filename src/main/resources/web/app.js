// Control. Parameters: ?demo=1, ?theme=light|dark, ?lang=de|en, ?view=live|history, ?period=day|week|month|year|total, ?date=YYYY-MM-DD,
// ?weather=night|sun|clouds|overcast|snow|snowsun
import { getJson } from "./auth.js";
import { BarChart, DayChart } from "./chart.js";
import * as D from "./data.js";
import { demo } from "./demo.js";
import { formatDay, formatDays, formatTime, kwh, language, load as loadTexts, num, t, weekStart } from "./i18n.js";
import { drawHouse, keyFigures, sentence } from "./live.js";
import { showSetup } from "./setup.js";

const $ = (id) => document.getElementById(id);
const parameter = new URLSearchParams(location.search);
const isDemo = parameter.get("demo") === "1";
const get = isDemo ? (path) => demo(path) : (path) => getJson(`solarenergydashboard/${path}`);

const languages = [...(navigator.languages || [navigator.language])];
await loadTexts(parameter.get("lang") ? [parameter.get("lang")] : languages);
document.documentElement.lang = language();
document.querySelectorAll("[data-text]").forEach((e) => { e.textContent = t(e.dataset.text); });
document.querySelectorAll("[data-label]").forEach((e) => { e.setAttribute("aria-label", t(e.dataset.label)); if (e.tagName === "BUTTON") e.title = t(e.dataset.label); });

const known = (e, field) => (e.unknown?.includes(field) ? null : e[field]);
const about = (e, field) => kwh(known(e, field), e.estimated?.includes(field) || e.partial?.includes(field));
const short = (e, field) => (known(e, field) === null ? "–" : num(e[field]));
const remark = (e) => [e?.estimated ? t("estimated") : "", e?.unknown || e?.partial ? t("incomplete") : ""].filter(Boolean).join(" · ");
const flow = (v, plus, minus) => t(Math.abs(v) < 0.005 ? "idle" : v > 0 ? plus : minus);
const CURVES = {
    pv: { name: "pv", day: (e) => [about(e, "pv"), t("generated")], now: () => "" },
    home: { name: "home", day: (e) => [about(e, "home"), t("consumed")], now: () => "" },
    grid: { name: "grid", title: "fromGrid", day: (e) => [about(e, "import"), t("fedIn", { v: short(e, "export") })], now: (v) => flow(v, "importing", "exporting") },
    battery: { name: "battery", title: "fromBattery", day: (e) => [about(e, "discharge"), t("charged", { v: short(e, "charge") })], now: (v) => flow(v, "discharging", "charging") }
};
const ASPECTS = {
    origin: { sum: "home", name: "homeTotal", parts: [{ field: "direct", color: "pv", name: "solarDirect" }, { field: "discharge", color: "battery", name: "fromBattery" }, { field: "import", color: "grid", name: "gridShare" }] },
    usage: { sum: "pv", name: "solarTotal", parts: [{ field: "direct", color: "home", name: "toHome" }, { field: "charge", color: "battery", name: "toBattery" }, { field: "export", color: "grid", name: "toGrid" }] }
};

const choice = (name, allowed, otherwise) => (allowed.includes(parameter.get(name)) ? parameter.get(name) : otherwise);
let zone = Intl.DateTimeFormat().resolvedOptions().timeZone; // replaced by the one of openHAB with the first answer
const today = () => D.dayOf(Date.now(), zone);
const firstDay = weekStart();
let view = choice("view", ["live", "history"], parameter.has("period") || parameter.has("date") ? "history" : "live");
let period = choice("period", D.PERIODS, "day");
let date = D.isDay(parameter.get("date")) ? parameter.get("date") : today();
let hasBattery = true;
let aspect = "origin", compare = false, request = 0, energy = null, state = null, lastLive = null;
const curves = () => Object.keys(CURVES).filter((n) => n !== "battery" || hasBattery);
const parts = () => ASPECTS[aspect].parts.filter((p) => p.color !== "battery" || hasBattery);
const startOf = (d, n = 0) => D.startOf(period, d, n, firstDay);

const say = (text, link) => {
    const all = text || (isDemo ? t("demo") : "");
    $("message").hidden = !all;
    if ($("message").dataset.shown === `${all}${link || ""}`) return;
    $("message").dataset.shown = `${all}${link || ""}`;
    $("message").textContent = all;
    if (link) {
        const a = document.createElement("a");
        Object.assign(a, { href: "/", target: "_top", textContent: t("loginLink") });
        $("message").append(" ", a);
    }
};
const failed = (error) => {
    $("footer").hidden = isDemo || error.status === 401 || error.status === 403;
    if (error.status === 401) say(t("login"), true);
    else if (error.status === 403) say(t("forbidden"));
    else { console.error(error); say(t("failed", { error: error.message })); }
};
const learn = (answer) => {
    if (answer.timeZone && answer.timeZone !== zone) {
        const was = today();
        zone = answer.timeZone;
        if (date === was) date = today();
    }
    if (answer.colors) window.applyColors(answer.colors);
    if (typeof answer.battery === "boolean") hasBattery = answer.battery;
};

// ---- tiles ----
const tile = (color, on, onClick) => {
    const b = document.createElement("button");
    b.type = "button";
    b.innerHTML = '<span class="name"><i></i><span class="text"></span><b class="switch"></b></span><span class="value"></span><span class="extra"></span>';
    b.setAttribute("aria-pressed", String(on));
    if (color) b.style.setProperty("--color", `var(--${color})`);
    else { b.disabled = true; b.querySelector("i").remove(); b.querySelector(".switch").remove(); b.setAttribute("aria-pressed", "true"); }
    b.addEventListener("click", () => b.setAttribute("aria-pressed", String(onClick())));
    $("legend").append(b);
    return (name, value, extra) => {
        b.querySelector(".text").textContent = name;
        b.querySelector(".value").textContent = value;
        b.querySelector(".extra").textContent = extra;
    };
};
let tiles = {}, tilesFor = "";
const buildTiles = () => {
    $("legend").replaceChildren();
    tiles = {};
    tilesFor = `${period === "day"}${hasBattery}${aspect}`;
    if (period === "day") {
        curves().forEach((n) => { tiles[n] = tile(n, dayChart.visible[n], () => { dayChart.toggle(n); return dayChart.visible[n]; }); });
    } else {
        tiles.sum = tile(null, true);
        parts().forEach((p) => { tiles[p.field] = tile(p.color, !barChart.off.has(p.field), () => { barChart.toggle(p.field); return !barChart.off.has(p.field); }); });
    }
};

// ---- day ----
const showDay = (time, values, old = {}) => {
    if (period !== "day" || !tiles.pv) return;
    $("reading").classList.toggle("active", time !== null);
    $("reading").textContent = time === null ? [compare ? t("dotted") : t("tapDay"), remark(energy)].filter(Boolean).join(" · ")
        : [t("at", { time: formatTime(time, zone) }), values.soc === null || !hasBattery ? "" : t("batteryAt", { v: num(values.soc, 0) })].filter(Boolean).join(" · ");
    curves().forEach((n) => {
        const c = CURVES[n], v = values[n];
        const [value, extra] = time === null ? (energy ? c.day(energy) : ["–", ""])
            : v === null ? ["–", ""] : [`${num(Math.abs(v), 2)} kW`, old[n] === undefined || old[n] === null ? c.now(v) : t("dayBefore", { v: num(old[n], 2) })];
        tiles[n](t(time === null && c.title ? c.title : c.name), value, extra);
    });
};
const dayChart = new DayChart($("chart"), showDay);

// ---- week to total ----
const showBar = (i) => {
    if (period === "day" || !state || !tiles.sum) return;
    const e = i === null ? null : state.list[i], w = e ? e.values : state.sum, a = ASPECTS[aspect];
    $("reading").classList.toggle("active", !!e);
    const hint = period === "total" && state.first ? t(state.counters ? "sinceStart" : "since", { date: formatDay(state.first, { dateStyle: "medium" }) }) : t("tapBar");
    $("reading").textContent = [e ? e.long : hint, remark(w)].filter(Boolean).join(" · ");
    $("open").hidden = !e || !e.target || e.target.date > today();
    const all = parts().reduce((s, p) => s + (w[p.field] || 0), 0);
    const own = w.home > 0 && known(w, "home") !== null ? Math.round((1 - w.import / w.home) * 100) : null;
    const used = w.pv > 0 && known(w, "export") !== null ? Math.round(Math.min(1, Math.max(0, 1 - w.export / w.pv)) * 100) : null;
    const share = aspect === "origin" ? own : used;
    tiles.sum(t(a.name), about(w, a.sum), share === null ? "" : t(aspect === "origin" ? "selfSupplied" : "selfUsed", { v: share }));
    parts().forEach((p) => tiles[p.field](t(p.name), about(w, p.field), all > 0 ? `${Math.round((w[p.field] / all) * 100)} %` : ""));
};
const barChart = new BarChart($("bars"), showBar);

const heading = () => {
    const from = startOf(date), now = startOf(today()), f = formatDay;
    const isNow = from === now, isPrevious = from === startOf(now, -1), to = D.addDays(startOf(date, 1), -1);
    const [title, under] = {
        day: () => [isNow ? t("today") : isPrevious ? t("yesterday") : f(from, { weekday: "long" }), f(from, { day: "numeric", month: "long", year: "numeric" })],
        week: () => [t(isNow ? "thisWeek" : isPrevious ? "lastWeek" : "week"), formatDays(from, to, { day: "numeric", month: "short", year: "numeric" })],
        month: () => [f(from, { month: "long" }), from.slice(0, 4)],
        year: () => [from.slice(0, 4), t(isNow ? "yearSoFar" : "wholeYear")],
        total: () => [t("total"), t("allYears")]
    }[period]();
    $("title").textContent = title;
    $("date").textContent = under;
    $("next").disabled = $("current").disabled = from >= now;
    $("next").parentElement.hidden = period === "total";
};

const label = (e) => {
    const [short, long] = {
        week: [{ weekday: "short" }, { weekday: "short", day: "numeric", month: "long" }],
        month: [{ day: "numeric" }, { weekday: "short", day: "numeric", month: "long" }],
        year: [{ month: "narrow" }, { month: "long", year: "numeric" }],
        total: [{ year: "numeric" }, { year: "numeric" }]
    }[period];
    return { ...e, label: period === "month" ? String(Number(e.day.slice(8))) : formatDay(e.day, short), long: formatDay(e.day, long) };
};

const loadHistory = async (silent) => {
    const id = ++request, isDay = period === "day";
    if (!silent) {
        heading();
        $("chart").classList.toggle("nobattery", !hasBattery);
        $("chart").hidden = !isDay; $("bars").hidden = isDay;
        $("dayoption").hidden = !isDay; $("aspects").hidden = isDay;
        $("open").hidden = true;
        ["chart", "bars"].forEach((n) => $(n).classList.add("loading")); // old content must not stay below a new title
        buildTiles();
        energy = null; state = null;
        if (isDay) curves().forEach((n) => tiles[n](t(CURVES[n].title || CURVES[n].name), "–", ""));
        else { tiles.sum(t(ASPECTS[aspect].name), "–", ""); parts().forEach((p) => tiles[p.field](t(p.name), "–", "")); }
        $("reading").textContent = "";
    }
    try {
        if (isDay) {
            const shown = date;
            const [answer, before] = await Promise.all([get(`day?date=${shown}`), compare ? get(`day?date=${D.addDays(shown, -1)}`) : null]);
            if (id !== request) return;
            learn(answer);
            if (date !== shown) { loadHistory(false); return; } // it is another day in the time zone of openHAB
            if (tilesFor !== `true${hasBattery}${aspect}`) buildTiles();
            energy = answer.energy;
            $("chart").classList.toggle("nobattery", !hasBattery);
            const series = D.readSeries(answer);
            const moved = (row) => row.map((p) => ({ t: p.t + answer.from - before.from, v: p.v }));
            const old = before && D.readSeries(before);
            dayChart.set(series, { from: answer.from, to: answer.to, timeZone: zone, withSoc: hasBattery, previous: old && { pv: moved(old.pv), home: moved(old.home) } });
            const empty = curves().filter((n) => !series[n].length);
            if (empty.length !== curves().length) say(empty.length ? t("noCurve", { list: empty.map((n) => t(CURVES[n].name)).join(", ") }) : "");
            else await sayNothingStored("noDay", id);
        } else {
            const answer = await get("days");
            if (id !== request) return;
            learn(answer);
            if (tilesFor !== `false${hasBattery}${aspect}`) buildTiles();
            const { list, first } = D.bars(period, date, answer.days, today(), firstDay), shown = list.map(label);
            const counters = period === "total" ? answer.total : null, sum = counters || D.sum(list.map((e) => e.values));
            if (period === "total") shown.push({ label: t("total"), long: t(counters ? "sinceStartLong" : "allYears"), target: null, values: sum, total: true });
            state = { list: shown, first, sum, counters: Boolean(counters) };
            barChart.set(shown, parts(), !silent);
            if (shown.every((e) => !e.values.home && !e.values.pv && !e.values.unknown)) await sayNothingStored("noPeriod", id);
            else say(answer.pending && startOf(date) <= answer.pending ? t("loading") : "");
        }
        if (id === request) ["chart", "bars"].forEach((n) => $(n).classList.remove("loading"));
    } catch (error) {
        if (id === request) failed(error);
    }
};
const sayNothingStored = async (key, id) => {
    const info = await get("info");
    if (id === request) say(info.persistence ? info.loading ? t("loading") : t(key) : t("noPersistence"));
};

// ---- now ----
const testWeather = choice("weather", ["night", "sun", "clouds", "overcast", "snow", "snowsun"], null);
let weather = null, candidate = null, since = 0, checking = false;
const showLive = () => { if (lastLive) { drawHouse($("house"), lastLive); $("sentence").textContent = sentence(lastLive); } };
const loadLive = async () => {
    try {
        const answer = await get("live");
        if (view !== "live") return;
        learn(answer);
        if (!answer.configured) { await openSetup(true); return; }
        if (checking) closeSetup();
        const w = D.readLive(answer), now = Date.now(), next = testWeather || D.weather(w);
        // Only take over a change that lasts a minute, or single clouds make the picture flicker
        if (next !== candidate) { candidate = next; since = now; }
        if (!weather || now - since >= 60000) weather = next;
        w.weather = weather;
        lastLive = w;
        $("live").hidden = false;
        showLive();
        keyFigures($("figures"), w);
        say("");
    } catch (error) { if (view === "live") failed(error); }
};
new ResizeObserver(showLive).observe($("house"));

// ---- setup check ----
const openSetup = async (missing) => {
    checking = missing;
    await showSetup($("setup"), missing);
    view = missing ? view : "setup";
    ["live", "history"].forEach((n) => { $(n).hidden = true; });
    $("setup").hidden = false;
    $("footer").hidden = missing;
    $("check").textContent = t("close");
    say("");
};
const closeSetup = () => { checking = false; $("setup").hidden = true; $("footer").hidden = isDemo; $("check").textContent = t("setup"); };
$("check").textContent = t("setup");
$("footer").hidden = isDemo;
let viewBefore = view;
$("check").addEventListener("click", () => {
    if (view === "setup") { view = viewBefore; change(); return; }
    viewBefore = view;
    openSetup(false).then(() => scrollTo(0, 0)).catch(failed);
});

// ---- controls ----
// In openHAB the page runs without its header, so it needs its own way back
if (window.parent !== window) {
    $("close").hidden = false;
    $("close").addEventListener("click", () => {
        if (window.parent.history.length > 1) window.parent.history.back(); else window.parent.location.href = "/";
    });
}
const tabs = (id, value) => $(id).querySelectorAll("[data-value]").forEach((b) => b.setAttribute("aria-selected", String(b.dataset.value === value)));
const change = () => {
    closeSetup();
    tabs("views", view);
    tabs("periods", period);
    $("aspects").querySelectorAll("button").forEach((b) => b.setAttribute("aria-pressed", String(b.dataset.value === aspect)));
    $("live").hidden = view !== "live" || !lastLive;
    $("history").hidden = view !== "history";
    if (view === "live") { request++; loadLive(); } else loadHistory(false);
};
const onChoice = (id, set) => $(id).addEventListener("click", (e) => { const b = e.target.closest("[data-value]"); if (b) { set(b.dataset.value); change(); } });
onChoice("views", (v) => { view = v; });
onChoice("periods", (v) => { period = v; });
onChoice("aspects", (v) => { aspect = v; barChart.off.clear(); });
$("compare").addEventListener("click", () => { compare = !compare; $("compare").setAttribute("aria-pressed", String(compare)); loadHistory(true); });
$("open").addEventListener("click", () => { const target = state.list[barChart.selected].target; period = target.period; date = target.date; change(); });

const browse = (n) => {
    if (period === "total" || (n > 0 && $("next").disabled)) return;
    date = D.move(period, date, n, today(), firstDay);
    loadHistory(false);
};
$("previous").addEventListener("click", () => browse(-1));
$("next").addEventListener("click", () => browse(1));
$("current").addEventListener("click", () => { date = today(); loadHistory(false); });
// Swiping browses: always in the header, also in the bar chart. In the day chart dragging reads values.
["head", "bars"].forEach((id) => {
    let start = null;
    $(id).addEventListener("pointerdown", (e) => { start = e.pointerType === "mouse" ? null : [e.clientX, e.clientY]; });
    $(id).addEventListener("pointerup", (e) => {
        if (!start) return;
        const dx = e.clientX - start[0], dy = e.clientY - start[1];
        start = null;
        if (Math.abs(dx) > 50 && Math.abs(dx) > 2 * Math.abs(dy)) browse(dx > 0 ? -1 : 1);
    });
});

const isCurrent = () => startOf(date) === startOf(today());
let shownToday = today();
const tick = () => {
    if (document.hidden || view !== "history") return;
    if (today() !== shownToday) { // midnight: follow if the old current day was shown
        const followed = date === shownToday;
        shownToday = today();
        if (followed) date = shownToday;
        loadHistory(false);
    } else if (isCurrent()) loadHistory(true);
};
setInterval(() => { if (!document.hidden && view === "live") loadLive(); }, 5000);
setInterval(tick, 60000);
document.addEventListener("visibilitychange", () => { if (!document.hidden) { if (view === "live") loadLive(); else tick(); } });
change();
