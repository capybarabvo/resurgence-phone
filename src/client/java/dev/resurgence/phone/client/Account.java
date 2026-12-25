package dev.resurgence.phone.client;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import dev.resurgence.phone.ResurgencePhone;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import net.minecraft.client.Minecraft;

/**
 * The code of the phone. It is asked once in each run of the game, because on servers without the check of Mojang
 * anybody can come with the name of another. The code itself never leaves this computer: two keys are made from it, one
 * to prove it to the bridge and one to seal the copy of identity and friends that the bridge keeps for this account.
 */
final class Account {
	private Account() {}

	/** What a code is made of: numbers, letters and numbers, or words as the player likes. */
	static final int PIN = 0, PASSWORD = 1, WORD = 2;
	static final int MIN = 6, MAX = 12, MAX_TEXT = 32;
	/** Of the code that is asked now. */
	static int kind;
	/** The right code was given before, and is asked again because the phone was locked. */
	static boolean locked;

	/** What the screen of the code asks. */
	enum Ask { LOOKING, ENTER, CHOOSE, REPEAT, CHANGED }

	/** Kept on this computer, so the phone opens also without the bridge. */
	static final class Local {
		String check = "";
		int kind;
	}

	/** The copy on the bridge, sealed. */
	static final class Safe {
		Vault.Identity identity;
		Map<String, Store.Contact> contacts;
		Map<String, Store.Group> groups;
	}

	record Person(String id, String name, String link) {}

	private record Keys(String auth, byte[] seal) {}

	/** Back: the administrator of the bridge put an older copy in its place. */
	private record Answer(int code, byte[] body, boolean back) {}

	private static final Gson GSON = new Gson();
	private static final byte[] AAD = "resurgence phone vault 1".getBytes(StandardCharsets.US_ASCII);
	static Ask ask = Ask.LOOKING;
	/** True after the right code, until the game closes. */
	static boolean open;
	/** The keys are being made, or the bridge asked. */
	static boolean busy;
	/** The player is choosing another code. */
	static boolean changing;
	static String problem = "";
	private static String first = "";
	private static Local local;
	private static UUID id;
	private static String name;
	private static volatile Keys keys;
	private static int wrong;
	private static long waitUntil, safeAt;
	private static String safeSent = "";
	private static volatile boolean known;
	private static HttpClient http;
	private static final ExecutorService NET = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Resurgence Phone account");
		t.setDaemon(true);
		return t;
	});

	/** After the data of this player was read. */
	static void load() {
		id = Minecraft.getInstance().getUser().getProfileId();
		name = Minecraft.getInstance().getUser().getName();
		local = Store.read(file(), Local.class, new Local());
		kind = local.kind;
		ask = local.check.isEmpty() ? Ask.LOOKING : Ask.ENTER;
		if (ask == Ask.LOOKING) look();
	}

	private static Path file() {
		return Store.root().resolve("account.json");
	}

	/** Has this account chosen a code somewhere else? Without the bridge a new one is chosen, and told later. */
	private static void look() {
		NET.execute(() -> {
			int code = call("account", null, new byte[0], null).code;
			game(() -> {
				if (ask == Ask.LOOKING) ask = code == 200 ? Ask.ENTER : Ask.CHOOSE;
				PhoneUi.dirty();
			});
		});
	}

	static int max() {
		return kind == PIN ? MAX : MAX_TEXT;
	}

	/** Why this cannot be a new code of its kind; empty when it can. */
	static String weak(int kind, String code) {
		if (code.length() < MIN || code.length() > (kind == PIN ? MAX : MAX_TEXT)) return "code.short";
		if (kind == PIN && !code.matches("[0-9]+")) return "code.digits";
		if (kind == PASSWORD && !(code.matches(".*\\p{L}.*") && code.matches(".*[0-9].*"))) return "code.mixed";
		return "";
	}

	/** What was typed on the screen. The same letters are the same code on every keyboard. */
	static void enter(String typed) {
		String code = java.text.Normalizer.normalize(typed.strip(), java.text.Normalizer.Form.NFC);
		if (busy || ask == Ask.LOOKING || ask == Ask.CHANGED) return;
		problem = "";
		String weak = ask == Ask.CHOOSE ? weak(kind, code) : code.length() < MIN ? "code.short" : "";
		if (!weak.isEmpty()) {
			problem = PhoneUi.tr(weak);
			PhoneUi.dirty();
			return;
		}
		switch (ask) {
			case CHOOSE -> {
				first = code;
				ask = Ask.REPEAT;
			}
			case REPEAT -> {
				ask = Ask.CHOOSE;
				if (!first.equals(code)) problem = PhoneUi.tr("code.different");
				else if (changing) change(code);
				else choose(code);
				first = "";
			}
			default -> check(code);
		}
		PhoneUi.dirty();
	}

	private static void check(String code) {
		long left = waitUntil - System.currentTimeMillis();
		if (left > 0) {
			problem = PhoneUi.tr("code.wait", left / 1000 + 1);
			return;
		}
		busy = true;
		NET.execute(() -> {
			Keys k = make(code);
			boolean right = hash(k).equals(local.check);
			// a code changed on another computer, or an account that is new here: the bridge decides
			// the code was forgotten, and the administrator of the bridge took it away
			boolean free = !right && !local.check.isEmpty() && call("account", null, new byte[0], null).code == 410;
			Answer a = right || free ? null : login(k);
			game(() -> {
				busy = false;
				if (free) {
					ask = Ask.CHOOSE;
				} else if (right) {
					if (changing) ask = Ask.CHOOSE;
					else if (locked) unlock();
					else opened(k, null);
				} else if (a.code == 200 && !changing) {
					opened(k, a.body);
				} else if (a.code == 404 && local.check.isEmpty()) {
					ask = Ask.CHOOSE;
				} else {
					problem = PhoneUi.tr(a.code == 429 ? "code.many" : a.code == 0 && local.check.isEmpty() ? "bridge.off" : "code.wrong");
					if (a.code == 401 || !local.check.isEmpty()) wrong++;
					if (wrong >= 5) {
						wrong = 0;
						waitUntil = System.currentTimeMillis() + 30_000;
					}
				}
				PhoneUi.dirty();
			});
		});
	}

	private static void choose(String code) {
		busy = true;
		NET.execute(() -> {
			Keys k = make(code);
			Answer a = login(k);
			game(() -> {
				busy = false;
				if (a.code == 401 || a.code == 429) { // meanwhile somebody chose one for this account
					ask = Ask.ENTER;
					problem = PhoneUi.tr("code.taken");
				} else {
					opened(k, a.code == 200 ? a.body : null);
				}
				PhoneUi.dirty();
			});
		});
	}

	private static void change(String code) {
		busy = true;
		String safe = safe();
		NET.execute(() -> {
			Keys k = make(code);
			Answer a = call("code", keys.auth, seal(k, safe), k.auth);
			game(() -> {
				busy = changing = false;
				ask = Ask.ENTER;
				if (a.code == 200) {
					keys = k;
					remember(k);
				} else {
					kind = local.kind;
				}
				PhoneUi.go(PhoneUi.App.SETTINGS);
				PhoneUi.toast(PhoneUi.tr(a.code == 200 ? "code.changed" : "bridge.off"));
			});
		});
	}

	/** Another code from the settings: first the old one. */
	static void startChange() {
		changing = true;
		kind = local.kind;
		ask = Ask.ENTER;
		problem = "";
	}

	/** The player left the screen of the code. */
	static void stopChange() {
		if (busy) return;
		if (changing) kind = local.kind;
		changing = false;
		first = problem = "";
		if (open) ask = Ask.ENTER;
		else if (ask == Ask.REPEAT) ask = Ask.CHOOSE;
	}

	private static void remember(Keys k) {
		local.check = hash(k);
		local.kind = kind;
		Store.write(file(), local);
	}

	private static void unlock() {
		locked = false;
		wrong = 0;
		PhoneUi.go(PhoneUi.App.HOME);
	}

	private static void opened(Keys k, byte[] safe) {
		keys = k;
		locked = false;
		ask = Ask.ENTER;
		wrong = 0;
		if (safe != null) {
			unseal(k, safe);
			known = true;
		}
		remember(k);
		open = true;
		Friends.open();
		PhoneUi.go(PhoneUi.App.HOME);
		safeAt = 0;
	}

	private static void unseal(Keys k, byte[] safe) {
		if (safe.length <= 28) return;
		try {
			byte[] plain = Vault.open(k.seal, Arrays.copyOf(safe, 12), AAD, safe, 12, safe.length - 12);
			restore(GSON.fromJson(new String(plain, StandardCharsets.UTF_8), Safe.class));
		} catch (GeneralSecurityException | JsonParseException e) {
			ResurgencePhone.LOG.warn("The copy of the account cannot be read", e);
		}
	}

	/** Identity and friends from another computer. Friends made here with another identity are asked again. */
	private static void restore(Safe s) {
		if (s == null || s.identity == null || s.identity.linkPublic == null) return;
		if (!s.identity.linkPublic.equals(Vault.b64(Vault.linkPublic))) {
			Map<String, Store.Contact> before = new LinkedHashMap<>(Store.book.contacts);
			Store.writeIdentity(s.identity);
			Vault.use(s.identity);
			Store.book.contacts.clear();
			Store.book.groups.clear();
			if (s.contacts != null) Store.book.contacts.putAll(s.contacts);
			Store.askAgain(before);
		} else if (s.contacts != null) {
			s.contacts.forEach(Store.book.contacts::putIfAbsent);
		}
		if (s.groups != null) s.groups.forEach(Store.book.groups::putIfAbsent);
		Store.saveBook();
	}

	/** What the bridge keeps, without the messages. */
	private static String safe() {
		Safe s = new Safe();
		s.identity = Vault.identity;
		s.contacts = new LinkedHashMap<>();
		Store.book.contacts.forEach((key, c) -> {
			Store.Contact o = new Store.Contact();
			o.name = c.name;
			o.key = c.key;
			o.game = c.game;
			o.phone = c.phone;
			s.contacts.put(key, o);
		});
		s.groups = new LinkedHashMap<>();
		Store.book.groups.forEach((key, g) -> {
			Store.Group o = new Store.Group();
			o.id = g.id;
			o.name = g.name;
			o.owner = g.owner;
			o.members = g.members;
			o.version = g.version;
			o.over = g.over;
			s.groups.put(key, o);
		});
		return GSON.toJson(s);
	}

	static void tick() {
		Minecraft mc = Minecraft.getInstance();
		if (id == null) return;
		if (!id.equals(mc.getUser().getProfileId())) { // another account without a new start: its data were never read
			if (ask != Ask.CHANGED) {
				ask = Ask.CHANGED;
				open = false;
				PhoneUi.go(PhoneUi.App.LOCK);
			}
			return;
		}
		long now = System.currentTimeMillis();
		if (!open || now < safeAt) return;
		safeAt = now + 40_000;
		String safe = safe();
		if (known && safe.equals(safeSent)) return;
		Keys k = keys;
		NET.execute(() -> {
			if (!known) {
				Answer a = login(k);
				int code = a.code;
				if (a.back) {
					game(() -> {
						unseal(k, a.body);
						PhoneUi.toast(PhoneUi.tr("account.back"));
					});
					known = true;
					return; // what is here now is sent next time, with what came back in it
				}
				if (code == 401) {
					game(Account::changedElsewhere);
					return;
				}
				if (code != 200 && code != 201) return;
				known = true;
			}
			int code = call("vault", k.auth, seal(k, safe), null).code;
			if (code == 200) game(() -> safeSent = safe);
			else if (code == 409 || code == 401 || code == 410) known = false; // changed by the administrator: asked again next time
		});
	}

	/** This code opened the phone here, but the account has another one now. */
	private static void changedElsewhere() {
		open = false;
		local = new Local();
		Store.write(file(), local);
		ask = Ask.ENTER;
		problem = PhoneUi.tr("code.elsewhere");
		PhoneUi.go(PhoneUi.App.CODE);
	}

	/** People with a phone whose name starts like this; null when the bridge does not answer. */
	static void find(String text, Consumer<List<Person>> then) {
		Keys k = keys;
		if (k == null || !text.matches("[A-Za-z0-9_]{2,16}")) {
			then.accept(List.of());
			return;
		}
		NET.execute(() -> {
			Answer a = call("find?name=" + text, k.auth, null, null);
			List<Person> all = null;
			try {
				if (a.code == 200) all = List.of(GSON.fromJson(new String(a.body, StandardCharsets.UTF_8), Person[].class));
			} catch (RuntimeException e) {
				ResurgencePhone.LOG.debug("Strange list of people", e);
			}
			List<Person> found = all;
			game(() -> then.accept(found));
		});
	}

	// ---- keys and network ----

	private static Keys make(String code) {
		try {
			PBEKeySpec spec = new PBEKeySpec(code.toCharArray(), ("resurgence phone code 1:" + id).getBytes(StandardCharsets.US_ASCII), 300_000, 512);
			byte[] all = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
			return new Keys(HexFormat.of().formatHex(all, 0, 32), Arrays.copyOfRange(all, 32, 64));
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	private static String hash(Keys k) {
		return HexFormat.of().formatHex(Vault.sha(("here:" + k.auth).getBytes(StandardCharsets.US_ASCII)));
	}

	private static byte[] seal(Keys k, String safe) {
		try {
			byte[] nonce = Vault.random(12);
			return Vault.join(nonce, Vault.seal(k.seal, nonce, AAD, safe.getBytes(StandardCharsets.UTF_8)));
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	private static Answer login(Keys k) {
		String body = GSON.toJson(Map.of("name", name, "link", hex(Vault.linkPublic), "sign", hex(Vault.signPublic)));
		return call("login", k.auth, body.getBytes(StandardCharsets.UTF_8), null);
	}

	private static String hex(byte[] d) {
		return HexFormat.of().formatHex(d);
	}

	/** The bridge knows this account with this code. */
	static boolean known() {
		return known;
	}

	/** Says who writes on Instacraft. */
	static void sign(HttpRequest.Builder b) {
		Keys k = keys;
		if (k != null) b.header("X-Id", id.toString()).header("X-Auth", k.auth);
	}

	/** Without a body it is a question. The code is 0 when the bridge cannot be reached. */
	private static Answer call(String path, String auth, byte[] body, String next) {
		try {
			if (http == null) http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
			HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(Bridge.base() + "/v3/" + path)).timeout(Duration.ofSeconds(12)).header("X-Id", id.toString());
			if (auth != null) b.header("X-Auth", auth).header("X-Link", hex(Vault.linkPublic)).header("X-Sign", hex(Vault.signPublic));
			if (next != null) b.header("X-Next", next);
			if (body != null) b.POST(HttpRequest.BodyPublishers.ofByteArray(body));
			HttpResponse<java.io.InputStream> r = http.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
			try (java.io.InputStream in = r.body()) {
				return new Answer(r.statusCode(), in.readNBytes(400_000), r.headers().firstValue("X-Back").isPresent());
			}
		} catch (IOException | RuntimeException e) {
			ResurgencePhone.LOG.debug("Account: bridge not reachable", e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		return new Answer(0, new byte[0], false);
	}

	private static void game(Runnable r) {
		Minecraft.getInstance().execute(r);
	}
}
