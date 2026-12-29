import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import vm from "node:vm";

const code = readFileSync(new URL("../src/main/resources/web/theme.js", import.meta.url), "utf8");

/** data-theme after loading, undefined if the system decides */
const theme = ({ search = "", chosen = null, app, mainUi } = {}) => {
    const root = { dataset: {}, toggleAttribute() {}, style: { setProperty() {}, removeProperty() {} } };
    const window = {
        location: { search }, localStorage: { getItem: (k) => (k === "openhab.ui:theme.dark" ? chosen : null) }, URLSearchParams,
        document: { documentElement: root }, matchMedia: () => ({ matches: false }), addEventListener() {}, innerWidth: 400, innerHeight: 800,
        MutationObserver: class { observe() {} }, OHApp: app,
    };
    window.window = window;
    window.parent = mainUi === undefined ? window
        : { document: { documentElement: { classList: { contains: (c) => c === "dark" && mainUi === "dark" } } }, addEventListener() {}, innerWidth: 400, innerHeight: 800 };
    vm.runInNewContext(code, window);
    return root.dataset.theme;
};

test("light and dark follow the page, the main UI, the app and the system, in this order", () => {
    const app = (mode) => ({ preferDarkMode: () => mode });
    assert.equal(theme(), undefined);
    assert.equal(theme({ app: app("dark") }), "dark");
    assert.equal(theme({ app: app("light") }), "light");
    assert.equal(theme({ app: app("dark"), chosen: "light" }), "light");
    assert.equal(theme({ app: app("light"), mainUi: "dark" }), "dark");
    assert.equal(theme({ app: app("dark"), chosen: "dark", search: "?theme=light" }), "light");
});

test("other or older apps leave it to the system", () => {
    assert.equal(theme({ app: {} }), undefined);
    assert.equal(theme({ app: { preferDarkMode: () => "auto" } }), undefined);
    assert.equal(theme({ app: { preferDarkMode: () => { throw new Error(); } } }), undefined);
});
