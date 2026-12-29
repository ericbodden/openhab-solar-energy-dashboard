import assert from "node:assert/strict";
import { test } from "node:test";
import * as D from "../src/main/resources/web/data.js";

test("day of a moment depends on the time zone of openHAB", () => {
    const t = Date.UTC(2026, 11, 28, 23, 30);
    assert.equal(D.dayOf(t, "Europe/Berlin"), "2026-12-29");
    assert.equal(D.dayOf(t, "America/New_York"), "2026-12-28");
});
test("periods and week start", () => {
    assert.equal(D.startOf("week", "2026-12-29"), "2026-12-28");
    assert.equal(D.startOf("week", "2026-12-27"), "2026-12-21");
    assert.equal(D.startOf("week", "2026-12-29", 0, 7), "2026-12-27");
    assert.equal(D.startOf("month", "2026-01-31", -1), "2025-12-01");
    assert.equal(D.startOf("year", "2026-05-05", 1), "2027-01-01");
    assert.ok(D.isDay("2028-02-29") && !D.isDay("2026-02-29") && !D.isDay("x") && !D.isDay(null));
});
test("browsing keeps the day and stops today", () => {
    assert.equal(D.move("month", "2026-03-31", -1, "2026-12-29"), "2026-02-28");
    assert.equal(D.move("year", "2024-02-29", 1, "2026-12-29"), "2025-02-28");
    assert.equal(D.move("day", "2026-12-28", 1, "2026-12-29"), "2026-12-29");
    assert.equal(D.move("month", "2026-11-30", 1, "2026-12-29"), "2026-12-29");
    assert.equal(D.move("day", "2026-10-25", -1, "2026-12-29"), "2026-10-24");
});
test("bars add up", () => {
    const day = (pv) => ({ pv, direct: 1, charge: 0, discharge: 0, import: 1, export: pv - 1, home: 2 });
    const days = { "2025-12-31": day(3), "2026-01-01": day(4), "2026-01-02": { ...day(5), estimated: ["pv"] } };
    const year = D.bars("year", "2026-06-01", days, "2026-12-29");
    assert.equal(year.list.length, 12);
    assert.equal(year.list[0].values.pv, 9);
    assert.equal(year.list[0].values.estimated.join(), "pv");
    assert.equal(year.first, "2025-12-31");
    assert.deepEqual(D.bars("total", "2026-01-01", days, "2026-12-29").list.map((b) => b.values.pv), [3, 9]);
    assert.equal(D.bars("month", "2026-02-10", days, "2026-12-29").list.length, 28);
    assert.equal(D.bars("week", "2026-01-01", days, "2026-12-29").list[2].values.pv, 3);
    assert.equal(D.bars("total", "2026-01-01", {}, "2026-12-29").first, null);
});
test("days without records are unknown, not zero", () => {
    const off = { pv: 7, estimated: ["pv"], import: 0, home: 0, unknown: ["import", "home"] }, on = { pv: 3, import: 5, home: 8 };
    assert.deepEqual(D.sum([off]).unknown, ["import", "home"]);
    const both = D.sum([off, on, undefined]);
    assert.equal(both.unknown, undefined);
    assert.deepEqual(both.partial, ["import", "home"]);
    assert.equal(both.home, 8);
    assert.deepEqual(D.sum([both, on]).partial, ["import", "home"]);
});
test("solar goes to the house first", () => {
    assert.deepEqual(D.flows({ pv: 5, home: 1, battery: -3, grid: -1 }),
        [{ from: "pv", to: "home", kw: 1 }, { from: "pv", to: "battery", kw: 3 }, { from: "pv", to: "grid", kw: 1 }]);
    assert.deepEqual(D.flows({ pv: null, home: 1, battery: null, grid: 1 }), [{ from: "grid", to: "home", kw: 1 }]);
});
test("missing live values stay missing", () => {
    const w = D.readLive({ battery: false, values: { pv: 1500 } });
    assert.equal(w.pv, 1.5);
    assert.equal(w.grid, null);
    assert.equal(w.hasBattery, false);
});
test("weather with and without sensors", () => {
    const none = { pv: 0, light: null, temperature: null, expected: null, peak: 0 };
    assert.equal(D.weather(none), "night");
    assert.equal(D.weather({ ...none, pv: 2 }), "sun");
    assert.equal(D.weather({ ...none, pv: 0.5, expected: 4 }), "overcast");
    assert.equal(D.weather({ ...none, pv: 1.6, expected: 4 }), "clouds");
    const winter = { pv: 0.02, light: 3000, temperature: 0, expected: 2, peak: 9.5 };
    assert.equal(D.weather(winter), "snow");
    assert.equal(D.weather({ ...winter, light: 20000 }), "snowsun");
    assert.equal(D.weather({ ...winter, peak: 0 }), "overcast"); // size of the system unknown
    assert.equal(D.weather({ ...winter, temperature: 12 }), "overcast");
});
test("hours of days with 23, 24 and 25 hours", () => {
    const of = (from, to) => D.hours(Date.parse(from), Date.parse(to), "Europe/Berlin").map((h) => h.hour);
    assert.equal(of("2026-06-01T00:00+02:00", "2026-06-02T00:00+02:00").length, 25);
    const spring = of("2026-03-29T00:00+01:00", "2026-03-30T00:00+02:00");
    assert.ok(!spring.includes(2) && spring.length === 24);
    const autumn = of("2026-10-25T00:00+02:00", "2026-10-26T00:00+01:00");
    assert.equal(autumn.filter((h) => h === 2).length, 2);
});
