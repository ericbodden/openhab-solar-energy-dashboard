// Setup check: which item plays which role, and what is missing.
import { getJson } from "./auth.js";
import { num, t } from "./i18n.js";

const SETTINGS = "/settings/services/org.openhab.solarenergydashboard";
const GROUPS = {
    groupPower: ["pv", "home", "grid", "battery", "soc", "car"],
    groupTotal: ["pvTotal", "directTotal", "importTotal", "exportTotal", "chargeTotal", "dischargeTotal"],
    groupDay: ["pvDay", "directDay", "importDay", "exportDay", "chargeDay", "dischargeDay"],
    groupExtra: ["forecast", "expected", "light", "temperature", "cleanliness"]
};
const UNIT = { soc: "%", cleanliness: "%", light: "lx", temperature: "°C", forecast: "kWh" };
const NAMES = { sungrow: "Sungrow", evcc: "evcc", forecast: "solarforecast" };
const unit = (role) => UNIT[role] || (/Total$|Day$/.test(role) ? "kWh" : "W");

const node = (tag, text, attributes = {}) => {
    const n = document.createElement(tag);
    if (text) n.textContent = text; // item names and states are never put in as HTML
    Object.entries(attributes).forEach(([k, v]) => n.setAttribute(k, v));
    return n;
};

/** State of a role: [ok | bad | none, short text] */
export const judge = (r, info) => {
    if (!r.items) {
        const has = (role) => info.roles.some((o) => o.role === role && o.items);
        const balanced = (r.role === "home" && has("pv") && has("grid")) || (r.role === "grid" && has("pv") && has("home"));
        if (balanced) return ["ok", t("derived")];
        return ["pv", "grid"].includes(r.role) ? ["bad", t("missing")] : ["none", t("notNeeded")];
    }
    if (!r.exists) return ["bad", t("noItem")];
    if (r.value === null || r.value === undefined) return ["bad", t("noValue")];
    const curve = !["car", "forecast", "expected", "light", "temperature", "cleanliness"].includes(r.role);
    return curve && !r.stored ? ["bad", t("notStored")] : ["ok", t("found")];
};

const line = (r, info) => {
    const [state, text] = judge(r, info), li = node("li", "", { "data-state": state });
    const value = r.value === null || r.value === undefined ? text : `${num(r.value, Math.abs(r.value) < 100 ? 1 : 0)} ${unit(r.role)}`;
    const channels = Object.entries(r.channels || {}).map(([p, c]) => `${NAMES[p] || p}: ${c.join(" / ")}`).join(", ");
    const small = r.items ? [r.items.join(" + "), r.byHand ? t("byHand") : "", r.others?.length ? t("others", { list: r.others.join(", ") }) : "", state === "bad" ? text : ""].filter(Boolean).join(" · ")
        : channels ? t("needs", { list: channels }) : "";
    li.append(node("i"), node("b", t(`role.${r.role}`)), node("span", value), node("small", small));
    return li;
};

/** @param missing whether the page has nothing else to show */
export const showSetup = async (el, missing, load = getJson) => {
    const info = await load("solarenergydashboard/info");
    const intro = node("section", "", { class: "card" });
    intro.append(node("h2", t(missing ? "setupNone" : "setup")), node("p", t(missing ? "setupHelp" : "setupOk")),
        node("p", info.persistence ? t("storedIn", { name: info.persistence }) : t("noStore")),
        node("a", t("settings"), { href: SETTINGS, target: "_top", class: "settings" }));
    const cards = Object.entries(GROUPS).map(([group, roles]) => {
        const list = roles.map((n) => info.roles.find((r) => r.role === n)).filter(Boolean);
        const totals = GROUPS.groupTotal.some((n) => info.roles.find((r) => r.role === n)?.items);
        if (!list.length || (group === "groupDay" && totals && !list.some((r) => r.items))) return null;
        const card = node("section", "", { class: "card" }), ul = node("ul");
        ul.append(...list.map((r) => line(r, info)));
        card.append(node("h2", t(group)), ul);
        return card;
    }).filter(Boolean);
    el.replaceChildren(intro, ...cards);
    return info;
};
