// Signs the jars in ../consegna and puts them in public/, from where "wrangler deploy" sends them to the phones.
//   node release.mjs            version from ../gradle.properties, news from ../consegna/novita.json
//   node release.mjs check <address>   what the phones find there is whole and signed
// The key stays on this computer, outside the repository. Whoever has it can install programs on every phone.
import { createHash, createPrivateKey, createPublicKey, generateKeyPairSync, sign, verify } from "node:crypto";
import { copyFileSync, existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";

const root = join(import.meta.dirname, ".."), folder = join(homedir(), ".resurgence-phone"), keyFile = join(folder, "update.key");
if (process.argv[2] === "new-key") {
	if (existsSync(keyFile)) throw new Error("There is already a key: " + keyFile);
	mkdirSync(folder, { recursive: true });
	writeFileSync(keyFile, generateKeyPairSync("ed25519").privateKey.export({ type: "pkcs8", format: "pem" }), { mode: 0o600, flag: "wx" });
}
const key = createPrivateKey(readFileSync(keyFile));
const pub = createPublicKey(key).export({ type: "spki", format: "der" }).subarray(-32).toString("hex");
if (process.argv[2] === "check") {
	const at = process.argv[3], get = async p => { const r = await fetch(at + p); if (!r.ok) throw new Error(p + " " + r.status); return Buffer.from(await r.arrayBuffer()); };
	const { signed, signature } = JSON.parse(await get("/update.json")), release = JSON.parse(signed);
	if (!verify(null, Buffer.from(signed), createPublicKey(key), Buffer.from(signature, "base64"))) throw new Error("Bad signature");
	for (const [game, f] of Object.entries(release.files)) {
		const jar = await get(`/mod/resurgence-phone-${game}.jar`);
		if (jar.length !== f.size || createHash("sha256").update(jar).digest("hex") !== f.sha256) throw new Error("Not the signed file: " + game);
	}
	console.log("all good", release.version, Object.keys(release.files));
	process.exit();
}
if (process.argv[2]) {
	console.log("public key", pub);
	process.exit();
}
if (!readFileSync(join(root, "src/client/java/dev/resurgence/phone/client/Updates.java"), "utf8").includes(pub)) throw new Error("The phones do not know this key");

const version = process.env.VERSION ?? /^version=(.+)$/m.exec(readFileSync(join(root, "gradle.properties"), "utf8"))[1].trim();
const from = process.env.JARS ?? join(root, "consegna"), to = process.env.OUT ?? join(import.meta.dirname, "public"), files = {};
rmSync(to, { recursive: true, force: true });
mkdirSync(join(to, "mod"), { recursive: true });
for (const [game, name] of [["1.21.11", `resurgence-phone-${version}.jar`], ["26.2", `resurgence-phone-${version}+26.2.jar`]]) {
	const jar = readFileSync(join(from, name));
	copyFileSync(join(from, name), join(to, "mod", `resurgence-phone-${game}.jar`));
	files[game] = { name, size: jar.length, sha256: createHash("sha256").update(jar).digest("hex") };
}
const signed = JSON.stringify({ version, news: JSON.parse(readFileSync(join(root, "consegna/novita.json"), "utf8")), files });
writeFileSync(join(to, "update.json"), JSON.stringify({ signed, signature: sign(null, Buffer.from(signed), key).toString("base64") }));
console.log("ready", version, files);
