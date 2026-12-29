import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { setTexts } from "../src/main/resources/web/i18n.js";
import { bar, keyFigures } from "../src/main/resources/web/live.js";

const en = JSON.parse(readFileSync(new URL("../src/main/resources/web/i18n/en.json", import.meta.url), "utf8"));
setTexts("en", en, en);
const widths = (html) => [...html.matchAll(/width:([\d.]+)%/g)].map((m) => +m[1]);
const figures = (values) => {
    const el = {};
    keyFigures(el, { hasBattery: true, battery: 0, soc: 100.4, home: 1, car: 0, cleanliness: null, forecast: 2.1, today: { pv: 3.1, export: 0, import: 1, home: 4 }, ...values });
    return el.innerHTML.split('<div class="figure"').slice(1);
};

test("a bar above 100 % is split where 100 % was", () => {
    assert.deepEqual(widths(bar(150)), [66.7]);
    assert.match(bar(150), /class="split".*class="beyond"/);
    for (const share of [0, 42, 100, null, undefined, NaN, -3]) assert.doesNotMatch(bar(share), /split/);
    assert.deepEqual(widths(bar(-3)), [0]);
});
test("what the home used is not shown if a part of it was not recorded", () => {
    const [, , home] = figures({ today: { pv: 3.1, export: 0, import: 1, home: 1, unknown: ["discharge", "home"] } });
    assert.match(home, /<b>–<\/b>/);
    assert.doesNotMatch(home, /self/);
});
test("only a beaten forecast splits the bar", () => {
    const [battery, solar, home] = figures({});
    assert.deepEqual(widths(solar), [67.7]);
    assert.match(solar, /beyond/);
    assert.match(solar, /exceeded/);
    for (const other of [battery, home, figures({ forecast: 6.2 })[1], figures({ forecast: null })[1], figures({ today: null })[1]]) assert.doesNotMatch(other, /beyond/);
    assert.deepEqual(widths(figures({ forecast: 6.2 })[1]), [50]);
});
