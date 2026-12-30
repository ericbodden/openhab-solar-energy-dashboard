import assert from "node:assert/strict";
import { test } from "node:test";
import { axis, condense, curve, digits, gapOf, nearest } from "../src/main/resources/web/chart.js";
import { pulse } from "../src/main/resources/web/live.js";

const M = 60000;
test("axis always contains zero and round values", () => {
    assert.deepEqual(axis(0, 9).values, [0, 2, 4, 6, 8]);
    assert.ok(axis(-3.3, 4.1).values.includes(0));
});
test("condensing keeps peaks and splits at gaps", () => {
    const calm = Array.from({ length: 20 }, (_, i) => ({ t: i * M, v: 1 }));
    assert.equal(condense(calm, 10 * M, 0.1)[0].length, 2);
    calm[5].v = 9;
    assert.ok(condense(calm, 10 * M, 0.1)[0].some((p) => p.v === 9));
    assert.equal(condense([{ t: 0, v: 1 }, { t: 60 * M, v: 1 }], M, 1).length, 2);
});
test("hourly values of old days are one curve", () => {
    const hourly = Array.from({ length: 24 }, (_, i) => ({ t: i * 60 * M, v: i }));
    assert.equal(condense(hourly, M, 100).length, 1);
    hourly.splice(8, 5);
    assert.equal(condense(hourly, M, 100).length, 2);
    assert.equal(nearest(hourly, 25 * M, gapOf(hourly)).v, 0);
});
test("curve of one, two and many points", () => {
    assert.equal(curve([]), "");
    assert.match(curve([[1, 2]]), /^M1\.0,2\.0/);
    assert.ok(!curve([[0, 0], [1, 5], [2, 5], [3, 0]]).includes("NaN"));
});
test("nearest value, nothing in gaps", () => {
    assert.equal(nearest([{ t: 0, v: 1 }, { t: 10 * M, v: 2 }], 7 * M).v, 2);
    assert.equal(nearest([{ t: 0, v: 1 }], 60 * M), null);
    assert.equal(nearest([], 0), null);
});
test("pulses follow the direction and rest without power", () => {
    assert.equal(pulse("pv", 0).html, "");
    assert.ok(pulse("grid", -1).html.includes('keyPoints="1;0"'));
    assert.ok(!pulse("grid", 1).html.includes("keyPoints"));
});
test("costs of dirt", async () => {
    const { dirtCosts } = await import("../src/main/resources/web/live.js");
    const { setTexts } = await import("../src/main/resources/web/i18n.js");
    setTexts("en", {}, { cleanLoss: "{v}", cleanNow: "now" });
    assert.equal(dirtCosts({ cleanliness: 90, lastYear: 9600 }), "1,050");
    assert.equal(dirtCosts({ cleanliness: 90, lastYear: null }), "now");
});

test("labels of the axis differ, also for small values", () => {
    assert.deepEqual([0.01, 0.05, 0.1, 0.5, 1, 20].map(digits), [2, 2, 1, 1, 0, 0]);
    for (const max of [0.03, 0.12, 0.3, 0.7, 4, 90]) {
        const { values, step } = axis(0, max), labels = values.map((v) => v.toFixed(digits(step)));
        assert.equal(new Set(labels).size, labels.length, `${max}: ${labels}`);
    }
});
