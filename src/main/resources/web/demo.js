// Invented data for ?demo=1, no real measurements.
import { addDays, dayOf } from "./data.js";

const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;
export const today = () => dayOf(Date.now(), zone);
const midnight = (date) => { const [y, m, d] = date.split("-").map(Number); return new Date(y, m - 1, d).getTime(); };

const days = () => {
    const result = {}, end = today();
    for (let d = addDays(end, -670), i = 0; d <= end; d = addDays(d, 1), i++) {
        const [, m, day] = d.split("-").map(Number);
        const season = 0.5 - 0.5 * Math.cos(((m - 1 + day / 31 + 0.3) / 12) * 2 * Math.PI);
        const pv = (3 + 38 * season) * (0.55 + 0.45 * Math.sin(i * 2.4) ** 2), home = 11 + 9 * (1 - season) + 3 * Math.sin(i * 1.7);
        const direct = Math.min(pv, home * 0.45), charge = Math.min(pv - direct, 9), discharge = Math.min(charge * 0.93, home - direct);
        result[d] = { pv, direct, charge, discharge, import: home - direct - discharge, export: pv - direct - charge, home };
    }
    return result;
};

const day = (date) => {
    const from = midnight(date), to = midnight(addDays(date, 1)), end = Math.min(to, Date.now());
    const series = { pv: [], home: [], battery: [], grid: [], soc: [] };
    const e = { pv: 0, home: 0, charge: 0, discharge: 0, import: 0, export: 0 };
    let soc = 22;
    for (let t = from, i = 0; t < end; t += 60000, i++) {
        const h = i / 60, sun = h > 7.5 && h < 17 ? Math.sin(((h - 7.5) / 9.5) * Math.PI) : 0;
        const pv = Math.max(0, sun * (5.6 + 0.9 * Math.sin(i / 17) + 0.5 * Math.sin(i / 5)));
        const cooking = (h > 12 && h < 12.4) || (h > 18.5 && h < 19) ? 3.1 : 0;
        const home = 0.35 + 0.08 * Math.sin(i / 9) + (i % 95 < 14 ? 1.1 : 0) + cooking, rest = pv - home;
        const battery = rest > 0 && soc < 100 ? -Math.min(rest, 3) : rest < 0 && soc > 8 ? Math.min(-rest, 3) : 0;
        soc = Math.min(100, Math.max(0, soc - (battery / 60) * 10));
        const grid = home - pv - battery;
        series.pv.push([t, pv * 1000]); series.home.push([t, home * 1000]); series.battery.push([t, battery * 1000]);
        series.grid.push([t, grid * 1000]); series.soc.push([t, soc]);
        e.pv += pv / 60; e.home += home / 60; e.charge += Math.max(0, -battery) / 60; e.discharge += Math.max(0, battery) / 60;
        e.import += Math.max(0, grid) / 60; e.export += Math.max(0, -grid) / 60;
    }
    e.direct = e.home - e.discharge - e.import;
    return { date, timeZone: zone, from, to, battery: true, series, energy: e };
};

const live = () => ({
    time: Date.now(), timeZone: zone, configured: true, battery: true, peakPower: 8,
    values: { pv: 4600, home: 1350, battery: -2400, grid: -850, soc: 64, forecast: 21.4, light: 30000, temperature: 14, expected: 4800, cleanliness: 97 },
    today: { pv: 13.2, direct: 4.1, charge: 6.4, discharge: 1.8, import: 1.2, export: 2.7, home: 7.1 }
});

/** Same answers as the REST API */
export const demo = async (path) => {
    const [name, query] = path.split("?");
    if (name === "live") return live();
    if (name === "day") return day(new URLSearchParams(query).get("date"));
    if (name === "days") return { timeZone: zone, today: today(), battery: true, pending: null, days: days(), total: null };
    return { today: today(), timeZone: zone, roles: [], loading: false, battery: true, persistence: "rrd4j" };
};
