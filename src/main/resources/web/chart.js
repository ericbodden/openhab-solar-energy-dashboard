// Charts as SVG. Day: power on top, state of charge below, common time axis. Other periods: stacked bars.
import { hours } from "./data.js";
import { num, t as text } from "./i18n.js";

const GAP_MS = 20 * 60 * 1000;
/** Longest pause that does not count as a gap: rrd4j only keeps one value an hour of old days */
export const gapOf = (points) => {
    const spans = points.slice(1).map((p, i) => p.t - points[i].t).sort((a, b) => a - b);
    if (spans.length < 3) return GAP_MS;
    return Math.max(GAP_MS, 1.7 * (spans[spans.length >> 1] || 0));
};
const layout = () => globalThis.document?.documentElement.dataset.layout; // see theme.js
/** Height for a chart: fixed in portrait, what is left of the window on a tablet in landscape. below: everything under the chart */
export const heightFor = (el, normal, frame, below = 84) => {
    if (layout() !== "wide") return normal;
    const top = el.getBoundingClientRect().top + scrollY;
    return Math.round(Math.min(620, Math.max(150, innerHeight - top - frame - below)));
};
/** In the flat arrangement the page gives the height, and it may change alone, for example with a message */
const resized = (chart) => chart.el.clientWidth !== chart.width || (layout() === "flat" && chart.el.clientHeight !== chart.room);

// Home lies at the back as an area, so it stays visible when the grid line covers it exactly.
const POWER = ["home", "pv", "battery", "grid"];
const AREA = { home: [0.34, 0.2], pv: [0.24, 0.02] }; // opacity at the top and at the zero line

/** Decimal places that tell the grid values apart */
export const digits = (step) => Math.max(0, -Math.floor(Math.log10(step) + 1e-9));

/** Round grid values (always with zero); the axis ends just behind the data to waste no space. */
export const axis = (min, max, target = 5) => {
    const range = Math.max(max - min, 0.5);
    const raw = range / target;
    const p = 10 ** Math.floor(Math.log10(raw));
    const step = [1, 2, 5, 10].map((f) => f * p).find((s) => s >= raw * 0.75);
    const margin = range * 0.04, u = min < 0 ? min - margin : 0, o = max + margin;
    const values = [];
    for (let i = Math.ceil(u / step - 1e-9); i * step <= o; i++) values.push(i * step + 0); // + 0 turns -0 into 0
    return { min: u, max: o, step, values };
};

/** Condenses to time slots. Calm slots: mean. Others: minimum and maximum, so that peaks survive at any width. */
export const condense = (points, slot, threshold) => {
    const parts = [], gap = gapOf(points);
    let part = [], bin = [], index = null, last = null;
    const flush = () => {
        if (!bin.length) return;
        const mean = bin.reduce((s, p) => s + p.v, 0) / bin.length;
        const min = bin.reduce((a, p) => (p.v < a.v ? p : a)), max = bin.reduce((a, p) => (p.v > a.v ? p : a));
        if (max.v - min.v > threshold) part.push(...(min.t < max.t ? [min, max] : [max, min]));
        else part.push({ t: bin.reduce((s, p) => s + p.t, 0) / bin.length, v: mean });
        bin = [];
    };
    points.forEach((p) => {
        const n = Math.floor(p.t / slot);
        if (n !== index) { flush(); index = n; }
        if (last !== null && p.t - last > gap) { flush(); parts.push(part); part = []; }
        bin.push(p);
        last = p.t;
    });
    flush();
    parts.push(part);
    return parts.filter((s) => s.length > 0);
};

/** Smooth curve without overshoot (monotone cubic interpolation). */
export const curve = (p) => {
    const n = p.length, f = (z) => z.toFixed(1);
    if (n < 2) return n ? `M${f(p[0][0])},${f(p[0][1])}h.1` : "";
    const h = [], d = [], m = [];
    for (let i = 0; i < n - 1; i++) { h[i] = p[i + 1][0] - p[i][0] || 1e-6; d[i] = (p[i + 1][1] - p[i][1]) / h[i]; }
    m[0] = d[0]; m[n - 1] = d[n - 2];
    for (let i = 1; i < n - 1; i++) {
        m[i] = d[i - 1] * d[i] <= 0 ? 0
            : (3 * (h[i - 1] + h[i])) / ((2 * h[i] + h[i - 1]) / d[i - 1] + (h[i] + 2 * h[i - 1]) / d[i]);
    }
    let s = `M${f(p[0][0])},${f(p[0][1])}`;
    for (let i = 0; i < n - 1; i++) {
        const k = h[i] / 3;
        s += `C${f(p[i][0] + k)},${f(p[i][1] + m[i] * k)} ${f(p[i + 1][0] - k)},${f(p[i + 1][1] - m[i + 1] * k)} ${f(p[i + 1][0])},${f(p[i + 1][1])}`;
    }
    return s;
};

export const nearest = (points, t, gap = GAP_MS) => {
    let a = 0, b = points.length - 1;
    if (b < 0) return null;
    while (a < b) { const m = (a + b) >> 1; if (points[m].t < t) a = m + 1; else b = m; }
    const p = a > 0 && t - points[a - 1].t < points[a].t - t ? points[a - 1] : points[a];
    return Math.abs(p.t - t) <= gap / 2 ? p : null;
};

export class DayChart {
    constructor(el, onRead) {
        this.el = el;
        this.onRead = onRead;
        this.visible = { pv: true, home: true, battery: true, grid: true };
        this.opacity = { pv: 1, home: 1, battery: 1, grid: 1 };
        this.series = null;
        this.cursor = null;
        new ResizeObserver(() => { if (this.series && resized(this)) this.prepare(); }).observe(el);
        addEventListener("resize", () => { if (this.series && el.clientWidth) this.prepare(); }); // the height may change alone
        const animate = (e) => this.show(this.timeAt(e.clientX));
        el.addEventListener("pointerdown", animate);
        el.addEventListener("pointermove", (e) => { if (e.pointerType === "mouse" || e.buttons) animate(e); });
        el.addEventListener("pointerleave", (e) => { if (e.pointerType === "mouse") this.show(null); });
        document.addEventListener("pointerdown", (e) => { if (!e.composedPath().includes(el)) this.show(null); });
        el.addEventListener("keydown", (e) => {
            const step = { ArrowLeft: -5, ArrowRight: 5 }[e.key];
            if (e.key === "Escape") this.show(null);
            if (!step || !this.series) return;
            e.preventDefault();
            this.show((this.cursor ?? this.lastTime()) + step * 60000);
        });
    }

    lastTime() {
        return Math.max(this.from, ...Object.values(this.series).map((r) => (r.length ? r[r.length - 1].t : this.from)));
    }

    /** previous: optional series {pv, home}, already moved to the day shown; withSoc: whether there is a battery */
    set(series, { from, to, timeZone, withSoc, previous = null }) {
        const newDay = from !== this.from;
        Object.assign(this, { series, from, to, timeZone, withSoc, previous });
        this.gap = gapOf(series.pv.length ? series.pv : series.home);
        if (newDay) { this.cursor = null; this.span = null; }
        this.prepare();
        this.show(this.cursor);
    }

    toggle(name) {
        this.visible[name] = !this.visible[name];
        this.animate();
    }

    prepare() {
        this.width = this.el.clientWidth;
        if (!this.width) return;
        const pixels = this.width - 60;
        const slot = Math.max(60000, ((this.to - this.from) / pixels) * 1.6);
        this.parts = {};
        POWER.forEach((n) => { this.parts[n] = condense(this.series[n], slot, 0.15); });
        this.old = {};
        Object.entries(this.previous || {}).forEach(([n, r]) => { this.old[n] = condense(r, slot, 0.15); });
        this.parts.soc = condense(this.series.soc, slot, 5);
        this.animate(!this.span);
    }

    targetSpan() {
        let min = 0, max = 0;
        POWER.filter((n) => this.visible[n]).forEach((n) => [...this.parts[n], ...(this.old[n] || [])].flat().forEach((p) => {
            min = Math.min(min, p.v); max = Math.max(max, p.v);
        }));
        return axis(min > -0.05 ? 0 : min, Math.max(max, 0.5));
    }

    /** Axis and opacity glide to their new values. */
    animate(atOnce = false) {
        cancelAnimationFrame(this.frame);
        if (!this.parts) return;
        const target = this.targetSpan();
        const start = this.span || target, opacity = { ...this.opacity }, t0 = performance.now();
        const duration = atOnce || matchMedia("(prefers-reduced-motion: reduce)").matches ? 0 : 280;
        this.axisNow = target;
        const step = (t) => {
            const a = duration ? Math.min(1, Math.max(0, (t - t0) / duration)) : 1, k = 1 - (1 - a) ** 3;
            this.span = { min: start.min + (target.min - start.min) * k, max: start.max + (target.max - start.max) * k };
            POWER.forEach((n) => { this.opacity[n] = opacity[n] + ((this.visible[n] ? 1 : 0) - opacity[n]) * k; });
            this.draw();
            if (a < 1) this.frame = requestAnimationFrame(step);
        };
        step(t0);
    }

    x(t) { return this.left + ((t - this.from) / (this.to - this.from)) * (this.width - this.left - this.right); }
    y(v) { return this.top + ((this.span.max - v) / (this.span.max - this.span.min)) * this.height; }
    ySoc(v) { return this.topSoc + (1 - v / 100) * this.heightSoc; }

    draw() {
        Object.assign(this, { left: 38, right: 16, top: 34, heightSoc: 56 });
        this.height = heightFor(this.el, 230, this.withSoc ? 158 : 62);
        if (this.withSoc && this.height > 330) { this.heightSoc = 96; this.height -= 40; }
        const flat = layout() === "flat", between = flat ? 26 : 40;
        this.room = this.el.clientHeight;
        if (flat) {
            this.top = 24;
            this.heightSoc = Math.max(34, Math.round(this.room * 0.15));
            this.height = Math.max(60, this.room - this.top - (this.withSoc ? between + this.heightSoc : 0) - 20);
        }
        this.topSoc = this.top + this.height + (this.withSoc ? between : 0);
        if (!this.withSoc) this.heightSoc = 0;
        const bottom = this.topSoc + this.heightSoc, b = this.width, h = bottom + (flat ? 20 : 28), hoursAt = bottom + (flat ? 15 : 20), end = b - this.right;
        let s = `<svg viewBox="0 0 ${b} ${h}" height="${h}" aria-hidden="true"><defs>`;
        const y0 = this.y(0);
        Object.entries(AREA).forEach(([n, d]) => {
            s += `<linearGradient id="v-${n}" gradientUnits="userSpaceOnUse" x1="0" x2="0" y1="${this.top}" y2="${y0}"><stop stop-color="var(--${n})" stop-opacity="${d[0]}"/><stop offset="1" stop-color="var(--${n})" stop-opacity="${d[1]}"/></linearGradient>`;
        });
        s += `</defs><text class="title" x="16" y="${flat ? 12 : 18}">${text("powerIn")}</text>`;
        if (this.withSoc) s += `<text class="title" x="16" y="${this.topSoc - (flat ? 9 : 14)}">${text("socIn")}</text>`;

        const places = digits(this.axisNow.step);
        const line = (y, label, zero) => `<line x1="${this.left}" x2="${end}" y1="${y}" y2="${y}" stroke="var(--${zero ? "zero" : "lines"})"/><text x="${this.left - 7}" y="${y + 4}" text-anchor="end">${label}</text>`;
        this.axisNow.values.forEach((v) => {
            const y = this.y(v);
            if (y < this.top - 1 || y > this.top + this.height + 1) return;
            s += line(y, num(Math.abs(v) < 1e-9 ? 0 : v, places).replace("-", "−"), Math.abs(v) < 1e-9);
        });
        if (this.withSoc) [0, 50, 100].forEach((v) => { s += line(this.ySoc(v), v, v === 0); });

        // Only as many times as fit comfortably
        const perHour = (end - this.left) / 24;
        const every = [1, 2, 3, 4, 6, 12].find((n) => n * perHour >= 46) || 12;
        let last = null;
        hours(this.from, this.to, this.timeZone).forEach(({ t, hour }) => {
            if (hour % every || hour === last) return; // an hour occurs twice at the end of daylight saving time
            last = hour;
            s += `<text x="${this.x(t)}" y="${hoursAt}" text-anchor="middle">${hour === 0 ? text("hour0") : hour}</text>`;
        });

        const path = (part, y) => part.map((p) => [this.x(p.t), y(p.v)]);
        const area = (z, base) => `${curve(z)}L${z[z.length - 1][0].toFixed(1)},${base}L${z[0][0].toFixed(1)},${base}Z`;
        POWER.forEach((n) => {
            if (this.opacity[n] < 0.01) return;
            s += `<g opacity="${this.opacity[n].toFixed(2)}">`;
            (this.old[n] || []).forEach((part) => {
                s += `<path d="${curve(path(part, (v) => this.y(v)))}" fill="none" stroke="var(--${n})" stroke-width="1.25" stroke-dasharray="2 3" opacity=".75"/>`;
            });
            this.parts[n].forEach((part) => {
                const z = path(part, (v) => this.y(v));
                if (AREA[n] && z.length > 1) s += `<path d="${area(z, y0)}" fill="url(#v-${n})"/>`;
                s += `<path d="${curve(z)}" fill="none" stroke="var(--${n})" stroke-width="1.6" stroke-linejoin="round" stroke-linecap="round"/>`;
            });
            s += "</g>";
        });
        if (this.withSoc) this.parts.soc.forEach((part) => {
            const z = path(part, (v) => this.ySoc(Math.min(100, Math.max(0, v))));
            if (z.length > 1) s += `<path d="${area(z, bottom)}" fill="var(--battery)" opacity=".16"/>`;
            s += `<path d="${curve(z)}" fill="none" stroke="var(--battery)" stroke-width="1.75" stroke-linecap="round"/>`;
        });
        this.el.innerHTML = `${s}<g class="cursor"></g></svg>`;
        this.drawCursor();
    }

    timeAt(clientX) {
        if (!this.series) return null;
        const px = clientX - this.el.getBoundingClientRect().left;
        return this.from + ((px - this.left) / (this.width - this.left - this.right)) * (this.to - this.from);
    }

    show(t) {
        if (!this.series) return;
        this.cursor = t === null ? null : Math.min(this.lastTime(), Math.max(this.from, t));
        this.drawCursor();
        const values = {};
        if (this.cursor !== null) Object.keys(this.series).forEach((n) => { values[n] = nearest(this.series[n], this.cursor, this.gap)?.v ?? null; });
        const old = {};
        if (this.cursor !== null) Object.entries(this.previous || {}).forEach(([n, r]) => { old[n] = nearest(r, this.cursor, this.gap)?.v ?? null; });
        this.onRead(this.cursor, values, old);
    }

    drawCursor() {
        const g = this.el.querySelector(".cursor");
        if (!g) return;
        if (this.cursor === null) { g.innerHTML = ""; return; }
        const x = this.x(this.cursor);
        let s = `<line x1="${x}" x2="${x}" y1="${this.top}" y2="${this.topSoc + this.heightSoc}" stroke="var(--muted)"/>`;
        const dot = (n, y) => `<circle cx="${x}" cy="${y}" r="4.5" fill="var(--${n})" stroke="var(--card)" stroke-width="2"/>`;
        POWER.filter((n) => this.visible[n]).forEach((n) => {
            const p = nearest(this.series[n], this.cursor, this.gap);
            if (p) s += dot(n, Math.min(this.top + this.height, Math.max(this.top, this.y(p.v))));
        });
        const l = this.withSoc ? nearest(this.series.soc, this.cursor, this.gap) : null;
        if (l) s += dot("battery", this.ySoc(Math.min(100, Math.max(0, l.v))));
        g.innerHTML = s;
    }
}

/** Stacked bars for week, month, year and total. */
export class BarChart {
    constructor(el, onSelect) {
        Object.assign(this, { el, onSelect, list: null, selected: null, opacity: {}, off: new Set() });
        new ResizeObserver(() => { if (this.list && resized(this)) this.animate(true); }).observe(el);
        addEventListener("resize", () => { if (this.list && el.clientWidth) this.animate(true); });
        el.addEventListener("click", (e) => {
            if (!this.list) return;
            const i = Math.floor((e.clientX - el.getBoundingClientRect().left - this.left) / this.field);
            this.select(i >= 0 && i < this.list.length && i !== this.selected ? i : null);
        });
        el.addEventListener("keydown", (e) => {
            const s = { ArrowLeft: -1, ArrowRight: 1 }[e.key];
            if (e.key === "Escape") this.select(null);
            if (!s || !this.list) return;
            e.preventDefault();
            this.select(Math.min(this.list.length - 1, Math.max(0, this.selected === null ? (s > 0 ? 0 : this.list.length - 1) : this.selected + s)));
        });
    }

    /** parts: [{field, color}] from bottom to top */
    set(list, parts, fresh) {
        const same = !fresh && this.list && this.list.length === list.length;
        Object.assign(this, { list, parts });
        if (!same) { this.selected = null; this.heights = null; }
        this.animate();
        this.onSelect(this.selected);
    }

    toggle(field) {
        if (!this.off.delete(field)) this.off.add(field);
        this.animate();
    }

    select(i) { this.selected = i; if (this.width) this.draw(); this.onSelect(i); }

    animate(atOnce = false) {
        cancelAnimationFrame(this.frame);
        this.width = this.el.clientWidth;
        if (!this.width || !this.list) return;
        const target = this.list.map((s) => this.parts.map((t) => (this.off.has(t.field) ? 0 : Math.max(0, s.values[t.field]))));
        const start = this.heights || target.map((z) => z.map(() => 0));
        const max = Math.max(1, ...target.map((z) => z.reduce((a, b) => a + b, 0)));
        const startMax = this.heights ? this.max : max, t0 = performance.now();
        const duration = atOnce || matchMedia("(prefers-reduced-motion: reduce)").matches ? 0 : 320;
        this.axisNow = axis(0, max);
        const step = (t) => {
            const a = duration ? Math.min(1, Math.max(0, (t - t0) / duration)) : 1, k = 1 - (1 - a) ** 3;
            this.max = startMax + (max - startMax) * k;
            this.heights = target.map((z, i) => z.map((v, j) => (start[i][j] || 0) + (v - (start[i][j] || 0)) * k));
            this.draw();
            if (a < 1) this.frame = requestAnimationFrame(step);
        };
        step(t0);
    }

    draw() {
        const flat = layout() === "flat", b = this.width, top = flat ? 24 : 34, below = flat ? 20 : 28;
        this.room = this.el.clientHeight;
        const height = flat ? Math.max(60, this.room - top - below) : heightFor(this.el, 290, 62);
        const bottom = top + height, h = bottom + below, end = b - 12, labelsAt = bottom + (flat ? 15 : 20);
        const peak = Math.max(...this.axisNow.values);
        this.left = peak >= 10000 ? 62 : peak >= 1000 ? 50 : 38;
        this.field = (end - this.left) / this.list.length;
        const thickness = Math.min(44, Math.max(3, this.field * 0.68)), y = (v) => bottom - (v / (this.max * 1.04)) * height;
        let s = `<svg viewBox="0 0 ${b} ${h}" height="${h}" aria-hidden="true"><text class="title" x="16" y="${flat ? 12 : 18}">${text("energyIn")}</text>`;
        this.axisNow.values.forEach((v) => {
            const yy = y(v);
            if (yy < top - 1) return;
            s += `<line x1="${this.left}" x2="${end}" y1="${yy}" y2="${yy}" stroke="var(--${v === 0 ? "zero" : "lines"})"/><text x="${this.left - 7}" y="${yy + 4}" text-anchor="end">${num(v, digits(this.axisNow.step))}</text>`;
        });
        const room = Math.max(...this.list.map((e) => e.label.length)) * 7.5 + 10;
        const every = [1, 2, 5, 10].find((n) => n * this.field >= room) || 10;
        this.list.forEach((e, i) => {
            const center = this.left + (i + 0.5) * this.field, x = center - thickness / 2, chosen = i === this.selected;
            if (e.total && i > 0) s += `<line x1="${center - this.field / 2}" x2="${center - this.field / 2}" y1="${top}" y2="${labelsAt + 4}" stroke="var(--zero)" stroke-dasharray="2 4"/>`;
            if (chosen) s += `<rect x="${center - this.field / 2}" y="${top - 4}" width="${this.field}" height="${height + 4}" fill="var(--lines)" rx="4"/>`;
            if (every === 1 || i === 0 || ((i + 1) % every === 0)) s += `<text x="${center}" y="${labelsAt}" text-anchor="middle"${chosen ? ' class="title"' : ""}>${e.label}</text>`;
            const visible = this.heights[i].map((v, j) => [v, j]).filter(([v]) => (v / this.max) * height > 0.4);
            let base = 0;
            s += `<g opacity="${this.selected === null || chosen ? 1 : 0.5}">`;
            visible.forEach(([v, j], index) => {
                const o = y(base + v), u = y(base) - (index > 0 ? 1.5 : 0), hh = Math.max(0.5, u - o);
                const r = index === visible.length - 1 ? Math.min(4, thickness / 2, hh) : 0;
                s += `<path d="M${x},${u}V${o + r}q0,${-r} ${r},${-r}h${thickness - 2 * r}q${r},0 ${r},${r}V${u}Z" fill="var(--${this.parts[j].color})"/>`;
                base += v;
            });
            s += "</g>";
        });
        this.el.innerHTML = `${s}</svg>`;
    }
}
