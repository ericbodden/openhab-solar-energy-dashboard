import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { test } from "node:test";
import { choose, formatDay, kwh, LANGUAGES, setTexts, t } from "../src/main/resources/web/i18n.js";

const web = new URL("../src/main/resources/web/", import.meta.url);
const read = (f) => readFileSync(new URL(f, web), "utf8");
const texts = Object.fromEntries(LANGUAGES.map((l) => [l, JSON.parse(read(`i18n/${l}.json`))]));
const holes = (s) => (s.match(/\{\w+\}/g) || []).sort().join();

test("all languages have the same texts and placeholders", () => {
    assert.deepEqual(readdirSync(new URL("i18n/", web)).sort(), LANGUAGES.map((l) => `${l}.json`).sort());
    for (const l of LANGUAGES) {
        assert.deepEqual(Object.keys(texts[l]), Object.keys(texts.en), l);
        for (const k of Object.keys(texts.en)) { assert.ok(texts[l][k], `${l} ${k}`); assert.equal(holes(texts[l][k]), holes(texts.en[k]), `${l} ${k}`); }
    }
});
test("every text used exists and every text is used", () => {
    const code = readdirSync(web).filter((f) => /\.(js|html)$/.test(f)).map(read).join("\n");
    const known = new Set(Object.keys(texts.en));
    for (const [, k] of code.matchAll(/\b(?:t|text)\("([\w.]+)"/g)) assert.ok(known.has(k), k);
    for (const [, k] of code.matchAll(/data-(?:text|label)="(\w+)"/g)) assert.ok(known.has(k), k);
    for (const k of known) assert.ok(k.startsWith("role.") || new RegExp(`["\\s{]${k}[":]`).test(code), `unused: ${k}`);
});
test("the setup check names every role", () => {
    const roles = [...readFileSync(new URL("../src/main/java/org/openhab/ui/solarenergydashboard/internal/DashboardRole.java", import.meta.url), "utf8")
        .matchAll(/^ {4}[A-Z_]+\("(\w+)"/gm)].map((m) => m[1]);
    assert.ok(roles.length > 20);
    const setup = read("setup.js");
    roles.forEach((r) => { assert.ok(texts.en[`role.${r}`], r); assert.ok(setup.includes(`"${r}"`), r); });
});
test("language by preference with English as fallback", () => {
    assert.equal(choose(["fr-FR", "de-AT", "en"]), "de-AT");
    assert.equal(choose(["fr"]), "en");
    assert.equal(choose([undefined]), "en");
    setTexts("de-DE", texts.de, texts.en);
    assert.equal(t("clean", { v: 5 }), "5 % sauber");
    assert.equal(kwh(1234.5), "1.235 kWh");
    assert.equal(kwh(2.5, true), "≈ 2,5 kWh");
    assert.equal(kwh(null), "–");
    assert.equal(formatDay("2026-12-29", { day: "numeric", month: "long" }), "29. Dezember");
});
