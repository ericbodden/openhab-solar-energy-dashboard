// Invented evcc server for the real evcc binding: node fake-evcc.mjs [port] [state.json]. Serves /api/state and the websocket /ws.
import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { createServer } from "node:http";
const port = Number(process.argv[2] || 7070);
// 10 kW solar, car takes 6 kW, house 1.5 kW, battery charges 1 kW, 1.5 kW go to the grid (negative = feed-in / charging)
const invented = () => ({
    siteTitle: "Test", version: "0.300.0", currency: "EUR", interval: 10, pvPower: 10000, pvEnergy: 12345.6, homePower: 1500,
    grid: { power: -1500, energy: 4321.5 }, pv: [{ power: 10000, energy: 12345.6, title: "Roof" }],
    battery: { power: -1000, soc: 55, capacity: 10, energy: 0, devices: [{ power: -1000, soc: 55, capacity: 10, title: "Store" }] },
    batteryPower: -1000, batterySoc: 55, batteryCapacity: 10, batteryEnergy: 0, gridConfigured: true, pvConfigured: true, batteryConfigured: true,
    loadpoints: [{ title: "Garage", mode: "pv", charging: true, connected: true, enabled: true, chargePower: 6000, chargedEnergy: 3000, phasesActive: 3, chargerFeatureHeating: false }],
    vehicles: {}, statistics: {}, forecast: {}
});
const file = process.argv[3];
const state = () => (file ? JSON.parse(readFileSync(file, "utf8")) : invented());
const server = createServer((q, r) => {
    console.log(q.method, q.url);
    r.setHeader("Content-Type", "application/json");
    r.end(JSON.stringify(q.url.startsWith("/api/state") ? state() : { result: "ok" }));
});
server.on("upgrade", (q, socket) => {
    console.log("websocket", q.url);
    const accept = createHash("sha1").update(`${q.headers["sec-websocket-key"]}258EAFA5-E914-47DA-95CA-C5AB0DC85B11`).digest("base64");
    socket.write(`HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${accept}\r\n\r\n`);
    const send = () => {
        const text = Buffer.from(JSON.stringify(state()));
        if (text.length > 65535) throw new Error("state too long for this simple websocket");
        const head = text.length < 126 ? Buffer.from([0x81, text.length]) : Buffer.from([0x81, 126, text.length >> 8, text.length & 255]);
        socket.write(Buffer.concat([head, text]));
    };
    send();
    const timer = setInterval(send, 5000);
    socket.on("close", () => clearInterval(timer)).on("error", () => clearInterval(timer));
});
server.listen(port, "0.0.0.0", () => console.log(`fake evcc on ${port}`));
