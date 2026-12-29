import assert from "node:assert/strict";
import { test } from "node:test";

let store, calls, needLogin, tokenOk;
globalThis.localStorage = { getItem: () => store };
globalThis.location = { origin: "http://openhab:8080" };
globalThis.fetch = async (url, o) => {
    calls.push([url, o]);
    const answer = (status, body) => ({ ok: status < 400, status, json: async () => body });
    if (url === "/rest/auth/token") return tokenOk ? answer(200, { access_token: "T", expires_in: 3600 }) : answer(400, {});
    return !needLogin || o.headers.Authorization === "Bearer T" ? answer(200, { ok: 1 }) : answer(401, {});
};
let n = 0;
const load = async (s) => {
    ({ store, needLogin, tokenOk } = { store: null, needLogin: true, tokenOk: true, ...s }); calls = [];
    return (await import(`../src/main/resources/web/auth.js?${n++}`)).getJson;
};
const tokenCalls = () => calls.filter(([u]) => u === "/rest/auth/token").length;

test("reads without login where openHAB allows it", async () => {
    const getJson = await load({ needLogin: false, store: "R" });
    assert.deepEqual(await getJson("x"), { ok: 1 });
    assert.equal(tokenCalls(), 0);
});
test("uses the login of the main UI once for parallel requests", async () => {
    const getJson = await load({ store: "R" });
    await Promise.all([getJson("a"), getJson("b"), getJson("c")]);
    assert.equal(tokenCalls(), 1);
    await getJson("d");
    assert.equal(tokenCalls(), 1);
    assert.equal(calls.find(([u]) => u === "/rest/auth/token")[1].body.get("refresh_token"), "R");
});
test("reports 401 without login or with an expired session", async () => {
    await assert.rejects((await load({}))("x"), { status: 401 });
    await assert.rejects((await load({ store: "R", tokenOk: false }))("x"), { status: 401 });
});
