// node test/hub.mjs [address] : checks the bridge, by default the one on this computer
import crypto from "node:crypto";
import assert from "node:assert";
const BASE = process.argv[2] ?? "http://127.0.0.1:8787";
const RAW = Buffer.from("302a300506032b656e032100", "hex");
const pub = raw => crypto.createPublicKey({ key: Buffer.concat([RAW, raw]), format: "der", type: "spki" });
const sleep = ms => new Promise(r => setTimeout(r, ms));

class Phone {
	constructor() {
		const k = crypto.generateKeyPairSync("x25519");
		this.key = k.privateKey;
		this.pub = k.publicKey.export({ format: "der", type: "spki" }).subarray(-32);
		this.id = crypto.createHash("sha256").update(this.pub).digest().subarray(0, 16);
	}
	open(lie = false) {
		this.got = [];
		return new Promise(done => {
			const ws = this.ws = new WebSocket(BASE.replace(/^http/, "ws") + "/v2/phone");
			ws.binaryType = "arraybuffer";
			ws.onclose = e => { this.closed = e.code; done(e.code); };
			ws.onmessage = e => {
				const d = Buffer.from(e.data);
				if (d[0] === 0) {
					const theirs = d.subarray(1), secret = crypto.diffieHellman({ privateKey: this.key, publicKey: pub(theirs) });
					const proof = crypto.createHmac("sha256", secret).update("resurgence bridge 1").update(theirs).update(this.pub).digest();
					if (lie) proof[3] ^= 1;
					ws.send(Buffer.concat([Buffer.from([0]), this.pub, proof]));
				} else if (d[0] === 1) done("ready");
				else { this.got.push(d); this.on?.(d); }
			};
		});
	}
	send(kind, to, body) { this.ws.send(Buffer.concat([Buffer.from([kind]), to.id, Buffer.from(body)])); }
}
const a = new Phone(), b = new Phone(), liar = new Phone();
assert.equal(await liar.open(true), 1008, "a wrong proof must close");
assert.equal(await a.open(), "ready");
a.send(3, b, "first"); a.send(3, b, "second"); a.send(2, b, "lost");
await sleep(400);
assert.deepEqual(a.got.map(d => d[0]), [5], "only the signal without a letter is answered with 'absent'");
assert.equal(await b.open(), "ready"); await sleep(300);
assert.deepEqual(b.got.map(d => [d[0], d.subarray(1, 33).equals(a.pub), d.subarray(33).toString()]), [[2, true, "second"]], "the newest letter waits, with the true sender");
const old = b.ws; assert.equal(await b.open(), "ready"); await sleep(300);
assert.equal(b.got.length, 0, "a letter comes once"); assert.equal(old.readyState, 3, "one line for each phone");
b.on = d => b.send(4, a, d.subarray(33));
let times = []; const start = performance.now();
for (let i = 0; i < 100; i++) { const t = performance.now(); await new Promise(r => { a.on = r; a.send(4, b, crypto.randomBytes(800)); }); times.push(performance.now() - t); }
times.sort((x, y) => x - y);
console.log("there and back:", times[50].toFixed(2), "ms, worst of 100:", times[99].toFixed(2), "ms, all:", (performance.now() - start).toFixed(0), "ms");
b.on = null; b.got = []; for (let i = 0; i < 3000; i++) a.send(4, b, "flood");
await sleep(500);
a.send(4, b, crypto.randomBytes(50000)); a.ws.send("text"); for (let i = 0; i < 100 && !a.closed; i++) await sleep(100);
assert.equal(a.closed, 1003); console.log("flood of 3000: passed", b.got.length); assert.ok(b.got.length <= 1800);
// a store without the token, and with another token
const h = t => ({ headers: t ? { "X-Token": t } : {} }), T1 = "a".repeat(40) + Date.now(), T2 = "b".repeat(40);
assert.equal((await fetch(BASE + "/v1/events?after=0", h())).status, 403);
assert.equal((await fetch(BASE + "/v1/events", { method: "POST", body: "x".repeat(50), ...h(T1) })).status, 200);
assert.equal((await fetch(BASE + "/v1/events", { method: "POST", body: "x".repeat(9000), ...h(T1) })).status, 413);
assert.equal(Buffer.from(await (await fetch(BASE + "/v1/events?after=0", h(T1))).arrayBuffer()).length, 58);
const data = crypto.randomBytes(300000), hash = crypto.createHash("sha256").update(data).digest("hex"), own = "f".repeat(64), keep = crypto.createHash("sha256").update(own).digest("hex");
const photo = (m, o, body, t = T1) => fetch(BASE + "/v1/photo/" + hash, { method: m, body, headers: { "X-Token": t, ...(o ? { "X-Owner": o } : {}) } });
assert.equal((await photo("POST", keep, data)).status, 200); assert.equal((await photo("GET", null, undefined, T2)).status, 404);
assert.ok(Buffer.from(await (await photo("GET")).arrayBuffer()).equals(data)); assert.equal((await photo("DELETE", "e".repeat(64))).status, 403);
assert.equal((await photo("DELETE", own)).status, 200); assert.equal((await photo("GET")).status, 404);
console.log("all good"); process.exit(0);
