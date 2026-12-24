package dev.resurgence.phone.client;

import com.google.gson.Gson;
import dev.resurgence.phone.ResurgencePhone;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvents;

/** New versions of the mod. They lie next to the bridge, signed with a key that only the computer of the author has. */
final class Updates {
	private Updates() {}

	/** The other half of the key used by ponte-cloudflare/release.mjs. */
	private static final byte[] KEY = HexFormat.of().parseHex("a396faf9389e4c075e6e873f6e96edc69a84a0cc3b4ddd14dc3c36b666693d9e");
	/** What the player wants, in the order of the settings. */
	static final int ASK = 0, ALONE = 1, NEVER = 2;
	private static final int MAX_JAR = 50_000_000;
	private static final long AGAIN = 6 * 3_600_000L;

	private static final class Envelope {
		String signed, signature;
	}

	private static final class Release {
		String version;
		Map<String, String> news;
		Map<String, Jar> files;
	}

	private static final class Jar {
		String name, sha256;
		int size;
	}

	enum State { NONE, LOOKING, FOUND, LOADING, READY, FAILED }

	static volatile State state = State.NONE;
	private static volatile Release release;
	private static volatile Jar jar;
	private static volatile Path fresh;
	private static boolean told, armed;
	private static long looked;

	static String version() {
		return release == null ? "" : release.version;
	}

	static String news() {
		if (release == null || release.news == null) return "";
		String lang = Minecraft.getInstance().getLanguageManager().getSelected().startsWith("it") ? "it" : "en";
		return release.news.getOrDefault(lang, "");
	}

	/** Something the player has not dealt with yet. */
	static boolean waiting() {
		return state == State.READY || state == State.FOUND && !version().equals(Store.settings.skipped);
	}

	static void tick() {
		Minecraft mc = Minecraft.getInstance();
		if (Store.settings.updates != NEVER && System.currentTimeMillis() - looked > AGAIN) look();
		// once, when the player has settled in the world
		if (told || !waiting() || mc.player == null || mc.player.tickCount < 100) return;
		told = true;
		PhoneUi.note(new PhoneUi.Note("in", 0xFF2BA7A0, "Resurgence Phone " + version(), PhoneUi.tr(state == State.READY ? "update.ready_note" : "update.found_note"), PhoneUi.App.UPDATE, null, null));
		CallClient.play(SoundEvents.AMETHYST_BLOCK_RESONATE, 1.4F);
	}

	static void look() {
		if (state == State.LOOKING || state == State.LOADING || state == State.READY) return;
		looked = System.currentTimeMillis();
		state = State.LOOKING;
		work(() -> {
			Release r = open(get("/update.json", 100_000));
			Jar j = r.files.get(FabricLoader.getInstance().getModContainer("minecraft").orElseThrow().getMetadata().getVersion().getFriendlyString());
			if (j == null || !newer(r.version, running())) {
				release = null;
				state = State.NONE;
				return;
			}
			if (!j.name.matches("[A-Za-z0-9.+_-]+\\.jar") || j.size <= 0 || j.size > MAX_JAR) throw new IOException("Not a usable release");
			if (release == null || !release.version.equals(r.version)) told = false;
			jar = j;
			release = r;
			state = State.FOUND;
			if (Store.settings.updates == ALONE && mine() != null && !r.version.equals(Store.settings.skipped)) load();
		});
	}

	static void download() {
		if (state != State.FOUND && state != State.FAILED || release == null) return;
		if (mine() == null) {
			// not a plain file in the folder of the mods: the player has to put it there
			net.minecraft.util.Util.getPlatform().openUri(Bridge.base() + path());
			return;
		}
		work(Updates::load);
	}

	private static String path() {
		return "/mod/resurgence-phone-" + FabricLoader.getInstance().getModContainer("minecraft").orElseThrow().getMetadata().getVersion().getFriendlyString() + ".jar";
	}

	private static void load() throws Exception {
		state = State.LOADING;
		PhoneUi.dirty();
		byte[] data = get(path(), jar.size);
		if (!HexFormat.of().formatHex(Vault.sha(data)).equals(jar.sha256)) throw new IOException("The file is not the one that was signed");
		Path to = Store.here().resolve("update.jar");
		Files.createDirectories(to.getParent());
		Files.write(to, data);
		fresh = to;
		state = State.READY;
		synchronized (Updates.class) {
			if (!armed) Runtime.getRuntime().addShutdownHook(new Thread(Updates::install, "Resurgence Phone update"));
			armed = true;
		}
	}

	/** The game is closing: the exchange happens in a program that waits for the end. */
	private static void install() {
		Path old = mine();
		if (old == null) return;
		try {
			new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "-cp", fresh.toAbsolutePath().toString(), Swap.class.getName(),
					"" + ProcessHandle.current().pid(), old.toString(), fresh.toAbsolutePath().toString(), old.resolveSibling(jar.name).toString())
					.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
		} catch (IOException | RuntimeException e) {
			ResurgencePhone.LOG.warn("Cannot install the new version", e);
		}
	}

	/** The jar of this mod, or null when it is not a plain file in the folder of the mods. */
	static Path mine() {
		ModOrigin o = FabricLoader.getInstance().getModContainer(ResurgencePhone.ID).orElseThrow().getOrigin();
		if (o.getKind() != ModOrigin.Kind.PATH) return null;
		List<Path> all = o.getPaths();
		if (all.size() != 1 || !all.getFirst().toString().endsWith(".jar") || !Files.isRegularFile(all.getFirst())) return null;
		Path p = all.getFirst().toAbsolutePath().normalize();
		return p.getParent().equals(FabricLoader.getInstance().getGameDir().resolve("mods").toAbsolutePath().normalize()) ? p : null;
	}

	static String running() {
		return FabricLoader.getInstance().getModContainer(ResurgencePhone.ID).orElseThrow().getMetadata().getVersion().getFriendlyString();
	}

	static boolean newer(String a, String b) throws VersionParsingException {
		return Version.parse(a).compareTo(Version.parse(b)) > 0;
	}

	private static Release open(byte[] data) throws IOException {
		Envelope e = new Gson().fromJson(new String(data, StandardCharsets.UTF_8), Envelope.class);
		if (!Vault.verify(KEY, e.signed.getBytes(StandardCharsets.UTF_8), java.util.Base64.getDecoder().decode(e.signature))) throw new IOException("Not signed by the author");
		return new Gson().fromJson(e.signed, Release.class);
	}

	private static byte[] get(String path, int most) throws IOException, InterruptedException {
		try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build()) {
			HttpResponse<InputStream> r = http.send(HttpRequest.newBuilder(URI.create(Bridge.base() + path)).timeout(Duration.ofSeconds(20)).build(), HttpResponse.BodyHandlers.ofInputStream());
			// the limit of the request ends with its first bytes
			CompletableFuture.delayedExecutor(60, TimeUnit.SECONDS).execute(http::shutdownNow);
			try (InputStream in = r.body()) {
				if (r.statusCode() != 200) throw new IOException("The bridge answers " + r.statusCode());
				byte[] data = in.readNBytes(most + 1);
				if (data.length > most) throw new IOException("Longer than it should be");
				return data;
			}
		}
	}

	private interface Work {
		void run() throws Exception;
	}

	private static void work(Work w) {
		Thread t = new Thread(() -> {
			try {
				w.run();
			} catch (Exception e) {
				ResurgencePhone.LOG.info("New version not available: {}", e.toString());
				state = State.FAILED;
			}
			Minecraft.getInstance().execute(PhoneUi::dirty);
		}, "Resurgence Phone updates");
		t.setDaemon(true);
		t.start();
	}
}
