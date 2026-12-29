import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

const read = (f) => readFileSync(new URL(`../src/main/resources/${f}`, import.meta.url), "utf8");
const xml = read("OH-INF/config/config.xml");
const keys = (f) => read(`OH-INF/i18n/${f}`).split("\n").filter((l) => l.includes("=")).map((l) => l.split(" = ")[0]);

test("settings are translated completely", () => {
    assert.deepEqual(keys("solarenergydashboard_de.properties"), keys("solarenergydashboard.properties"));
    const known = new Set(keys("solarenergydashboard.properties"));
    const names = [...xml.matchAll(/<parameter name="([^"]+)"/g)].map((m) => m[1]);
    assert.ok(names.length > 30);
    names.forEach((n) => assert.ok(known.has(`ui.config.solarenergydashboard.${n}.label`), n));
});
test("default colours are those of the style sheet", () => {
    const css = read("web/style.css");
    const block = { light: css.slice(css.indexOf(":root {")), dark: css.slice(css.indexOf(':root[data-theme="dark"]')) };
    const found = [...xml.matchAll(/name="color\.(light|dark)\.(\w+)"[\s\S]*?<default>(#\w+)</g)];
    assert.equal(found.length, 8);
    found.forEach(([, theme, k, v]) => assert.equal(block[theme].match(new RegExp(`--${k}: (#\\w+)`))[1], v, `${theme} ${k}`));
});
test("the logo is the same everywhere", () => {
    const logo = readFileSync(new URL("../doc/logo.svg", import.meta.url), "utf8");
    assert.equal(read("web/icon.svg"), logo);
    const shapes = (s) => [...s.matchAll(/ d="([^"]+)"/g)].map((m) => m[1]);
    assert.deepEqual(shapes(read("web/tile.svg")), shapes(logo));
    assert.match(read("web/index.html"), /rel="icon"[^>]*href="icon\.svg"/);
});
