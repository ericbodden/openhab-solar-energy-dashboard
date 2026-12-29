import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { fileURLToPath } from "node:url";
import { ruleOf, select, SUITES } from "../.github/select-suites.mjs";

const root = fileURLToPath(new URL("..", import.meta.url));
const J = "src/main/java/org/openhab/ui/solarenergydashboard/internal/", W = "src/main/resources/web/";

test("only what a change can affect is tested", () => {
    assert.deepEqual(select(["README.md", "doc/day.png"]), { build: false, suites: [] });
    assert.deepEqual(select(["web-test/data.test.mjs"]), { build: true, suites: [] });
    assert.deepEqual(select([`${W}style.css`]).suites, ["dashboard", "login", "nobattery", "evcc"]);
    assert.deepEqual(select([`${J}EnergyMath.java`]).suites, SUITES.filter((s) => !["login", "notification"].includes(s)));
    assert.deepEqual(select([`${J}RoleResolver.java`]).suites, SUITES);
    assert.deepEqual(select(["test-instance/fake-evcc.mjs"]), { build: true, suites: ["channels"] });
    assert.deepEqual(select(["README.md", "test-instance/embed.mjs", "test-instance/evcc-demo.json"]).suites, ["dashboard", "channels"]);
    assert.deepEqual(select([]), { build: false, suites: [] });
});
test("unknown files and the CI itself run everything", () => {
    for (const f of ["something/new.txt", ".github/workflows/build.yml", ".github/select-suites.mjs", "pom.xml"]) assert.deepEqual(select([f]), { build: true, suites: SUITES }, f);
});
test("every suite exists in ci.sh, and every script it uses is assigned to it", () => {
    const script = readFileSync(`${root}/test-instance/ci.sh`, "utf8");
    const parts = Object.fromEntries([...script.matchAll(/^(\w+)\)(.*?);;$/gms)].map((m) => [m[1], m[2]]));
    assert.deepEqual(Object.keys(parts).sort(), [...SUITES].sort());
    for (const [suite, text] of Object.entries(parts)) {
        const used = [...text.matchAll(/node ([\w-]+\.mjs)/g)].map((m) => `test-instance/${m[1]}`);
        if (text.includes("oh.sh compare")) used.push("test-instance/compare.mjs");
        for (const [, scenario] of text.matchAll(/start ci-[\w-]+ \d+ ([\w-]+)/g)) used.push(`test-instance/scenarios/${scenario}/x`);
        used.forEach((f) => assert.ok(ruleOf(f)?.suites.includes(suite), `${f} is used by ${suite}`));
    }
});
test("no file is forgotten", () => {
    const files = execFileSync("git", ["ls-files"], { cwd: root, encoding: "utf8" }).split("\n").filter(Boolean);
    assert.deepEqual(files.filter((f) => !ruleOf(f) && !f.startsWith(".github/")), []);
});
