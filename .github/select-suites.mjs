// Decides which tests a change needs. Prints "build=…" and "suites=[…]" for GitHub Actions.
// node select-suites.mjs <base> <head>   compares two commits; without a usable base everything runs.
import { execFileSync } from "node:child_process";
import { pathToFileURL } from "node:url";

export const SUITES = ["dashboard", "login", "nobattery", "evcc", "channels", "notification"];
const NONE = { suites: [] }, UNIT = { unit: true, suites: [] }, ALL = { unit: true, suites: SUITES };
const only = (...suites) => ({ suites }), unitAnd = (...suites) => ({ unit: true, suites });
const PAGES = ["dashboard", "login", "nobattery", "evcc"]; // suites that open the page

/** The first matching rule counts. A file without a rule runs everything. */
export const RULES = [
    // documentation; the logo is compared with the copies in the add-on
    [/^doc\/logo\.svg$/, UNIT],
    [/^doc\//, NONE],
    [/^[^/]+\.md$/, NONE],
    [/^\.gitignore$/, NONE],
    [/^LICENSE$/, NONE],
    // the add-on
    [/^pom\.xml$/, ALL],
    [/^src\/test\//, UNIT],
    [/^web-test\//, UNIT],
    [/^src\/main\/java\/.*\/(EnergyMath|DayCalculator|DayRecord|History|PowerSeries|Sample)\.java$/, unitAnd("dashboard", "nobattery", "evcc", "channels")],
    [/^src\/main\/java\/.*\/(DashboardTile|NoStaleFilesFilter)\.java$/, unitAnd("dashboard", "login")],
    [/^src\/main\/java\/.*\/(EveningNotification|EveningSchedule|SunTimes|CloudConnector)\.java$/, unitAnd("notification")],
    [/^src\/main\/java\//, ALL],
    [/^src\/main\/resources\/web\/(tile|icon)\.svg$/, unitAnd("dashboard")],
    [/^src\/main\/resources\/web\//, unitAnd(...PAGES)],
    [/^src\/main\/resources\/OH-INF\//, unitAnd("dashboard", "notification")],
    // the tests with a real openHAB
    [/^test-instance\/(ci|oh)\.sh$/, only(...SUITES)],
    [/^test-instance\/Simulate\.java$/, only("dashboard", "login", "nobattery", "evcc", "channels", "notification")],
    [/^test-instance\/(login|signin)\.mjs$/, only("dashboard", "login")],
    [/^test-instance\/(embed|landscape|pages|phone|settings)\.mjs$/, only("dashboard")],
    [/^test-instance\/shots\.mjs$/, only(...PAGES)],
    [/^test-instance\/compare\.mjs$/, only("dashboard", "nobattery", "evcc")],
    [/^test-instance\/changes-only\.mjs$/, only("evcc")],
    [/^test-instance\/(fake-evcc|evcc-binding|evcc-demo|evcc-state|double)\.mjs$/, only("channels")],
    [/^test-instance\/(notification\.mjs$|fake-connector\/)/, only("notification")],
    [/^test-instance\/(video\.mjs$|scenarios\/tour\/)/, NONE], // the video tour, a tool
    [/^test-instance\/scenarios\/sungrow\//, only("dashboard", "login", "notification")],
    [/^test-instance\/scenarios\/empty\//, only("login")],
    [/^test-instance\/scenarios\/nobattery\//, only("nobattery")],
    [/^test-instance\/scenarios\/evcc\//, only("evcc")],
    [/^test-instance\/scenarios\/(evcc-binding|evcc-demo|double)\//, only("channels")],
    [/^test-instance\/evcc-demo\.json$/, only("channels")],
    // the CI itself
    [/^\.github\/release-notes\.mjs$/, UNIT],
    [/^\.github\/workflows\/release\.yml$/, NONE],
    [/^\.github\/ISSUE_TEMPLATE\//, NONE]
];

export const ruleOf = (file) => RULES.find(([pattern]) => pattern.test(file))?.[1];

export const select = (files) => {
    const found = files.map((f) => ruleOf(f) ?? ALL);
    const suites = SUITES.filter((s) => found.some((r) => r.suites.includes(s)));
    // the tests with openHAB need the JAR
    return { build: suites.length > 0 || found.some((r) => r.unit), suites };
};

const changed = (base, head) => {
    if (!base || /^0+$/.test(base)) return null;
    try {
        const git = (...a) => execFileSync("git", a, { encoding: "utf8" });
        const from = git("merge-base", base, head).trim(); // only what this branch changes, not what happened on main meanwhile
        return git("diff", "--name-only", "--no-renames", from, head).split("\n").filter(Boolean);
    } catch (error) {
        console.error(`cannot compare, running everything: ${error.message.split("\n")[0]}`);
        return null;
    }
};

if (import.meta.url === pathToFileURL(process.argv[1] ?? "").href) {
    const files = changed(process.argv[2], process.argv[3] || "HEAD");
    const result = files ? select(files) : { build: true, suites: SUITES };
    files?.forEach((f) => { const r = ruleOf(f); console.error(`${f}: ${r ? [r.unit ? "unit" : "", ...r.suites].filter(Boolean).join(" ") || "nothing" : "unknown, everything"}`); });
    console.log(`build=${result.build}`);
    console.log(`suites=${JSON.stringify(result.suites)}`);
}
