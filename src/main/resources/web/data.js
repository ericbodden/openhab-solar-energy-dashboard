// Conversions without DOM or network. Dates are calendar days "YYYY-MM-DD" in the time zone of openHAB, power in kW, energy in kWh.
export const ENERGY = ["pv", "direct", "charge", "discharge", "import", "export", "home"];
export const PERIODS = ["day", "week", "month", "year", "total"];

const two = (n) => String(n).padStart(2, "0");
const utc = (date) => new Date(`${date}T00:00:00Z`);
const iso = (y, m, d) => new Date(Date.UTC(y, m, d)).toISOString().slice(0, 10);
const parts = (date) => date.split("-").map(Number);

/** Day of a moment in a time zone */
export const dayOf = (time, timeZone) => {
    const p = Object.fromEntries(new Intl.DateTimeFormat("en-US", { timeZone, year: "numeric", month: "2-digit", day: "2-digit" })
        .formatToParts(new Date(time)).map((x) => [x.type, x.value]));
    return `${p.year}-${p.month}-${p.day}`;
};
export const isDay = (text) => /^\d{4}-\d\d-\d\d$/.test(text || "") && !Number.isNaN(utc(text).getTime()) && utc(text).toISOString().startsWith(text);
export const addDays = (date, n) => { const [y, m, d] = parts(date); return iso(y, m - 1, d + n); };

/** First day of the period containing date, moved by n periods. weekStart: 1 = Monday to 7 = Sunday */
export const startOf = (period, date, n = 0, weekStart = 1) => {
    const [y, m] = parts(date);
    if (period === "week") return addDays(date, -((utc(date).getUTCDay() - weekStart + 7) % 7) + 7 * n);
    if (period === "month") return iso(y, m - 1 + n, 1);
    if (period === "year") return iso(y + n, 0, 1);
    if (period === "total") return "2000-01-01";
    return addDays(date, n);
};

/** Moves by n periods and keeps the day (the 31st becomes the last day of short months), never beyond today */
export const move = (period, date, n, today, weekStart = 1) => {
    let next = addDays(date, period === "week" ? 7 * n : n);
    if (period === "month" || period === "year") {
        const [y, m, d] = parts(date), month = m - 1 + (period === "month" ? n : 12 * n);
        next = iso(y, month, Math.min(d, new Date(Date.UTC(y, month + 1, 0)).getUTCDate()));
    }
    return startOf(period, next, 0, weekStart) >= startOf(period, today, 0, weekStart) ? today : next;
};

export const sum = (list) => {
    const s = Object.fromEntries(ENERGY.map((k) => [k, 0]));
    const days = list.filter(Boolean), all = (name) => [...new Set(days.flatMap((r) => r[name] || []))];
    days.forEach((r) => { ENERGY.forEach((k) => { s[k] += r[k] || 0; }); });
    // unknown: no day has a value, partial: some days have none
    const missing = all("unknown"), unknown = missing.filter((k) => days.every((r) => r.unknown?.includes(k)));
    const partial = [...new Set([...all("partial"), ...missing.filter((k) => !unknown.includes(k))])], estimated = all("estimated");
    if (estimated.length) s.estimated = estimated;
    if (unknown.length) s.unknown = unknown;
    if (partial.length) s.partial = partial;
    return s;
};

/** Bars of a period: [{day, target: {period, date} | null, values}]; texts are added by the caller */
export const bars = (period, date, days, today, weekStart = 1) => {
    const all = Object.keys(days).filter((k) => days[k].home > 0 || days[k].pv > 0).sort();
    const prefix = (p) => sum(all.filter((k) => k.startsWith(p)).map((k) => days[k]));
    const list = [], from = startOf(period, date, 0, weekStart);
    if (period === "week" || period === "month") {
        const to = startOf(period, date, 1, weekStart);
        for (let d = from; d < to; d = addDays(d, 1)) list.push({ day: d, target: { period: "day", date: d }, values: sum([days[d]]) });
    } else if (period === "year") {
        for (let m = 1; m <= 12; m++) {
            const d = `${from.slice(0, 4)}-${two(m)}-01`;
            list.push({ day: d, target: { period: "month", date: d }, values: prefix(d.slice(0, 7)) });
        }
    } else {
        const last = Number(today.slice(0, 4));
        for (let y = all.length ? Number(all[0].slice(0, 4)) : last; y <= last; y++) {
            list.push({ day: `${y}-01-01`, target: { period: "year", date: `${y}-01-01` }, values: prefix(`${y}-`) });
        }
    }
    return { list, first: all[0] || null };
};

/** Splits the power (kW) into ways: solar goes to the house first, then to the battery, then to the grid. */
export const flows = ({ pv, home, battery, grid }) => {
    const plus = (v) => Math.max(0, v || 0);
    const source = { pv: plus(pv), battery: plus(battery), grid: plus(grid) };
    const target = { home: plus(home), battery: plus(-battery), grid: plus(-grid) };
    const list = [];
    [["pv", "home"], ["battery", "home"], ["grid", "home"], ["pv", "battery"], ["pv", "grid"], ["grid", "battery"], ["battery", "grid"]]
        .forEach(([from, to]) => {
            const kw = Math.min(source[from], target[to]);
            if (kw < 0.01) return;
            source[from] -= kw; target[to] -= kw;
            list.push({ from, to, kw });
        });
    return list;
};

/** Answer of /live in kW, missing values null */
export const readLive = (answer) => {
    const v = answer.values || {}, get = (k, f = 1) => (Number.isFinite(v[k]) ? v[k] * f : null);
    return {
        pv: get("pv", 0.001), home: get("home", 0.001), grid: get("grid", 0.001), battery: get("battery", 0.001),
        car: get("car", 0.001), expected: get("expected", 0.001), soc: get("soc"), forecast: get("forecast"),
        light: get("light"), temperature: get("temperature"), cleanliness: get("cleanliness"),
        hasBattery: Boolean(answer.battery), peak: answer.peakPower || 0, today: answer.today || null, lastYear: answer.lastYear || null
    };
};

/**
 * Guesses the weather from light and solar power: night | sun | clouds | overcast | snow | snowsun (snow on the roof, sunshine).
 * Without sensors only night or sun; with a forecast of the power also clouds. Snow needs light and temperature and is experimental:
 * in dull light a clean system delivers about 1.3 % of its peak power per 1000 lx. Direct sun dazzles the sensor, hence the cap.
 */
export const weather = ({ pv, light, temperature, expected, peak }) => {
    const kw = pv || 0, dark = Math.max(0.02, (peak || 0) * 0.002);
    if (light === null && kw < dark) return "night";
    if (light !== null && light < 200 && kw < dark) return "night";
    const sunny = light !== null && light >= 15000;
    if (peak && light !== null && light >= 800 && temperature !== null && temperature <= 6 && expected >= peak * 0.017
        && kw < 0.2 * peak * 0.0000128 * Math.min(light, 4000)) return sunny ? "snowsun" : "snow";
    if (sunny || !expected || expected < 0.1 || kw >= 0.6 * expected) return "sun";
    return kw < 0.3 * expected ? "overcast" : "clouds";
};

/** [[t, watt], …] of /day as [{t, v}] in kW */
export const readSeries = (answer) => {
    const s = answer.series || {}, read = (k, f) => (s[k] || []).map(([t, v]) => ({ t, v: v * f }));
    return { pv: read("pv", 0.001), home: read("home", 0.001), battery: read("battery", 0.001), grid: read("grid", 0.001), soc: read("soc", 1) };
};

/** Full hours between two times as [{t, hour}] in a time zone; days may have 23 or 25 of them */
export const hours = (from, to, timeZone) => {
    const f = new Intl.DateTimeFormat("en-US", { timeZone, hour: "numeric", minute: "numeric", hourCycle: "h23" }), list = [];
    for (let t = from; t < to; t += 1800000) {
        const p = Object.fromEntries(f.formatToParts(new Date(t)).map((x) => [x.type, Number(x.value)]));
        if (p.minute === 0) list.push({ t, hour: p.hour });
    }
    return [...list, { t: to, hour: 24 }];
};
