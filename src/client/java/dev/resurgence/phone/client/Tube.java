package dev.resurgence.phone.client;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.resurgence.phone.ResurgencePhone;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;

/**
 * The YouTube channel inside the phone. The page runs in the Edge or Chrome that is already on the computer, without a
 * window and with a profile of its own; its pictures come here and the clicks go there, through its DevTools socket.
 * The sound is played by the browser itself.
 */
final class Tube {
	private Tube() {}

	enum State { OFF, STARTING, ON, FAILED }

	static final Moving PICTURE = new Moving("tube");
	static final String CHANNEL = "https://m.youtube.com/@batixven";
	/** Size of the page in its own pixels, standing and on its side, and how many of them are in a unit of the phone. */
	private static final int W = 360, H = 652, WIDE_W = 720, WIDE_H = 360;
	static final double TOP = 16, HIGH = 290, UNIT = W / (double) Ui.W;
	/** Pictures a second at most, and how long the browser stays open when nobody looks. */
	private static final int GAP = 33, REST = 60_000;
	private static final Gson GSON = new Gson();
	/** Only the video, over the whole page: the browser refuses its own full screen here. */
	private static final String ALONE = "body *{visibility:hidden!important;transform:none!important;contain:none!important;filter:none!important}body{background:#000!important}"
			+ "video{visibility:visible!important;position:fixed!important;left:0!important;top:0!important;width:100vw!important;height:100vh!important;object-fit:contain!important;z-index:2147483647!important;background:#000!important}";
	/** Stops the videos when the game does not answer any more, sets the volume and tells what is on the page. */
	private static final String LOOK = """
			(()=>{window.rpT=Date.now();if(!window.rpI)window.rpI=setInterval(()=>{if(Date.now()-window.rpT>15000)document.querySelectorAll('video').forEach(v=>v.pause())},3000);
			const all=[...document.querySelectorAll('video')],v=all.find(v=>v.videoWidth&&!v.paused)||all.find(v=>v.videoWidth),a=document.activeElement;
			if(v){if(v.rpS!==v.currentSrc){v.rpS=v.currentSrc;v.muted=false}v.volume=%s}
			return JSON.stringify({w:v?v.videoWidth:0,h:v?v.videoHeight:0,plays:!!v&&!v.paused,url:location.href,types:!!a&&(a.tagName==='INPUT'||a.tagName==='TEXTAREA'||a.isContentEditable)})})()""";

	private static final class Seen {
		int w, h;
		boolean plays, types;
		String url = "";
	}

	static volatile State state = State.OFF;
	private static volatile Seen seen = new Seen();
	/** The player asked for the whole screen with the phone in front of the eyes. */
	private static boolean full;
	/** What the page was told, and what the last picture shows. */
	private static boolean lying, shownWide, pressed;
	private static long used, looked;
	private static volatile long painted;
	private static Browser browser;
	private static final ScheduledExecutorService WORKER = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "Resurgence Phone video page");
		t.setDaemon(true);
		return t;
	});

	/** One running browser. */
	private static final class Browser implements WebSocket.Listener {
		Process process;
		FileChannel lock;
		WebSocket socket;
		private int last;
		private CompletableFuture<?> sending = CompletableFuture.completedFuture(null);
		private final Map<Integer, CompletableFuture<JsonObject>> waiting = new ConcurrentHashMap<>();
		private final StringBuilder text = new StringBuilder();

		synchronized CompletableFuture<JsonObject> call(String method, Object params) {
			int id = ++last;
			CompletableFuture<JsonObject> answer = new CompletableFuture<>();
			waiting.put(id, answer);
			String line = GSON.toJson(Map.of("id", id, "method", method, "params", params));
			sending = sending.handle((a, b) -> null).thenCompose(x -> socket.sendText(line, true));
			return answer;
		}

		CompletableFuture<JsonObject> js(String code) {
			return call("Runtime.evaluate", Map.of("expression", code, "returnByValue", true, "userGesture", true));
		}

		@Override
		public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean end) {
			text.append(data);
			if (end) {
				String whole = text.toString();
				text.setLength(0);
				try {
					heard(JsonParser.parseString(whole).getAsJsonObject());
				} catch (RuntimeException e) {
					ResurgencePhone.LOG.debug("Strange answer of the browser", e);
				}
			}
			ws.request(1);
			return null;
		}

		private void heard(JsonObject o) {
			if (o.has("id")) {
				CompletableFuture<JsonObject> answer = waiting.remove(o.get("id").getAsInt());
				if (answer != null) answer.complete(o.has("result") ? o.getAsJsonObject("result") : new JsonObject());
			} else if (o.get("method").getAsString().equals("Page.screencastFrame")) {
				JsonObject p = o.getAsJsonObject("params");
				WORKER.execute(() -> picture(this, p));
			}
		}

		@Override
		public CompletionStage<?> onClose(WebSocket ws, int code, String why) {
			gone(this);
			return null;
		}

		@Override
		public void onError(WebSocket ws, Throwable e) {
			gone(this);
		}

		void end() {
			process.descendants().forEach(ProcessHandle::destroy);
			process.destroy();
			try {
				lock.close();
			} catch (IOException e) {
				ResurgencePhone.LOG.debug("Lock of the browser", e);
			}
		}
	}

	/** Another thread. The browser sends the next picture only after the answer to this one. */
	private static void picture(Browser b, JsonObject p) {
		try {
			BufferedImage img = Pictures.fromJpeg(Base64.getDecoder().decode(p.get("data").getAsString()), 1024);
			boolean wide = img.getWidth() > img.getHeight();
			BufferedImage out = wide ? lay(img) : img;
			Minecraft.getInstance().execute(() -> {
				if (b != browser) return;
				if (shownWide != wide) PhoneUi.dirty();
				shownWide = wide;
				PICTURE.show(out);
			});
		} catch (IOException | RuntimeException e) {
			ResurgencePhone.LOG.debug("Picture of the page", e);
		}
		long wait = painted + GAP - System.currentTimeMillis();
		painted = System.currentTimeMillis() + Math.max(0, wait);
		WORKER.schedule(() -> b.call("Page.screencastFrameAck", Map.of("sessionId", p.get("sessionId").getAsInt())), Math.max(0, wait), TimeUnit.MILLISECONDS);
	}

	/** Turned to the right, for the screen of a phone that is turned to the left. */
	static BufferedImage lay(BufferedImage img) {
		int w = img.getWidth(), h = img.getHeight();
		int[] from = img.getRGB(0, 0, w, h, null, 0, w);
		BufferedImage out = new BufferedImage(h, w, BufferedImage.TYPE_INT_RGB);
		int[] to = ((DataBufferInt) out.getRaster().getDataBuffer()).getData();
		for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) to[x * h + h - 1 - y] = from[y * w + x];
		return out;
	}

	private static List<Path> places() {
		List<Path> all = new ArrayList<>();
		String os = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT);
		if (os.contains("win")) {
			for (String base : new String[] {"ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA"}) {
				String dir = System.getenv(base);
				if (dir == null) continue;
				all.add(Path.of(dir, "Google", "Chrome", "Application", "chrome.exe"));
				all.add(Path.of(dir, "Microsoft", "Edge", "Application", "msedge.exe"));
				all.add(Path.of(dir, "BraveSoftware", "Brave-Browser", "Application", "brave.exe"));
			}
		} else if (os.contains("mac")) {
			all.add(Path.of("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"));
			all.add(Path.of("/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge"));
			all.add(Path.of("/Applications/Brave Browser.app/Contents/MacOS/Brave Browser"));
		} else {
			for (String n : new String[] {"google-chrome", "google-chrome-stable", "chromium", "chromium-browser", "microsoft-edge", "brave-browser"}) all.add(Path.of("/usr/bin", n));
		}
		return all.stream().filter(Files::isRegularFile).toList();
	}

	/** Opens the channel, or goes on where it was. Without a browser that can do this it opens outside of the game. */
	static void open() {
		used = System.currentTimeMillis();
		if (state == State.ON || state == State.STARTING) return;
		List<Path> found = places();
		if (found.isEmpty()) {
			PhoneUi.toast(PhoneUi.tr("tube.none"));
			outside();
			return;
		}
		state = State.STARTING;
		full = lying = shownWide = false;
		seen = new Seen();
		PICTURE.hide();
		Path home = Store.root();
		Thread t = new Thread(() -> start(found.getFirst(), home), "Resurgence Phone browser");
		t.setDaemon(true);
		t.start();
	}

	static void outside() {
		net.minecraft.util.Util.getPlatform().openUri("https://youtube.com/@batixven?si=urFfsVhp5pOcQgRO");
	}

	private static void start(Path exe, Path home) {
		Browser b = new Browser();
		HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
		try {
			// two games on one computer: each needs a folder of its own
			Path dir = null;
			for (int i = 0; b.lock == null && i < 4; i++) {
				dir = home.resolve(i == 0 ? "browser" : "browser" + i);
				Files.createDirectories(dir);
				FileChannel c = FileChannel.open(dir.resolve("used.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
				if (c.tryLock() != null) b.lock = c;
				else c.close();
			}
			if (b.lock == null) throw new IOException("All the folders are used");
			Path port = dir.resolve("DevToolsActivePort");
			leftover(http, port);
			Files.deleteIfExists(port);
			b.process = new ProcessBuilder(exe.toString(), "--headless=new", "--remote-debugging-port=0", "--user-data-dir=" + dir.toAbsolutePath(), "--no-first-run",
					"--no-default-browser-check", "--disable-extensions", "--disable-sync", "--autoplay-policy=no-user-gesture-required", "--hide-scrollbars",
					"--window-size=1000,1000", "--force-device-scale-factor=1.3333", "about:blank")
					.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
			long limit = System.currentTimeMillis() + 20_000;
			while (!Files.exists(port) || Files.readAllLines(port).size() < 2) {
				if (System.currentTimeMillis() > limit || !b.process.isAlive()) throw new IOException("The browser does not start");
				Thread.sleep(25);
			}
			String at = "http://127.0.0.1:" + Integer.parseInt(Files.readAllLines(port).getFirst());
			String page = null;
			for (JsonElement e : JsonParser.parseString(get(http, at + "/json/list")).getAsJsonArray()) {
				JsonObject o = e.getAsJsonObject();
				if (o.get("type").getAsString().equals("page")) page = o.get("webSocketDebuggerUrl").getAsString();
			}
			String version = JsonParser.parseString(get(http, at + "/json/version")).getAsJsonObject().get("Browser").getAsString().replaceAll(".*/(\\d+).*", "$1");
			b.socket = http.newWebSocketBuilder().buildAsync(URI.create(page), b).get(5, TimeUnit.SECONDS);
			b.call("Page.enable", Map.of());
			b.call("Browser.setDownloadBehavior", Map.of("behavior", "deny"));
			b.call("Emulation.setUserAgentOverride", Map.of("userAgent", "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/" + version + ".0.0.0 Mobile Safari/537.36"));
			shape(b, false);
			b.call("Page.navigate", Map.of("url", CHANNEL)).get(20, TimeUnit.SECONDS);
			Minecraft.getInstance().execute(() -> {
				browser = b;
				state = State.ON;
				PhoneUi.dirty();
			});
		} catch (Exception e) {
			ResurgencePhone.LOG.warn("Cannot open the channel in the phone", e);
			if (b.process != null) b.end();
			state = State.FAILED;
			PhoneUi.dirty();
		}
	}

	private static String get(HttpClient http, String url) throws IOException, InterruptedException {
		return http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5)).build(), HttpResponse.BodyHandlers.ofString()).body();
	}

	/** After a crash of the game the browser is still there and keeps its folder: it is asked to close. */
	private static void leftover(HttpClient http, Path port) throws InterruptedException {
		try {
			List<String> lines = Files.exists(port) ? Files.readAllLines(port) : List.of();
			if (lines.size() < 2) return;
			WebSocket ws = http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(2)).buildAsync(URI.create("ws://127.0.0.1:" + Integer.parseInt(lines.get(0)) + lines.get(1)), new WebSocket.Listener() {}).get(3, TimeUnit.SECONDS);
			ws.sendText("{\"id\":1,\"method\":\"Browser.close\"}", true).get(2, TimeUnit.SECONDS);
			Thread.sleep(1200);
		} catch (IOException | RuntimeException | java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
			// nobody there: the usual case
		}
	}

	/** The page as on a phone that stands, or on its side with nothing but the video. */
	private static void shape(Browser b, boolean wide) {
		b.call("Page.stopScreencast", Map.of());
		b.js("(()=>{let s=document.getElementById('rp');if(s)s.remove();" + (wide ? "s=document.createElement('style');s.id='rp';s.textContent=" + GSON.toJson(ALONE) + ";document.documentElement.appendChild(s)" : "") + "})()");
		b.call("Emulation.setDeviceMetricsOverride", Map.of("width", wide ? WIDE_W : W, "height", wide ? WIDE_H : H, "deviceScaleFactor", 0, "mobile", true,
				"screenOrientation", Map.of("type", wide ? "landscapePrimary" : "portraitPrimary", "angle", wide ? 90 : 0)));
		b.call("Page.startScreencast", Map.of("format", "jpeg", "quality", 70, "maxWidth", 960, "maxHeight", 960));
	}

	private static void gone(Browser b) {
		Minecraft.getInstance().execute(() -> {
			if (b != browser) return;
			close();
			PhoneUi.dirty();
		});
	}

	/** True while a wide video wants the phone on its side: always in the hand, with the button when it is raised. */
	static boolean wide() {
		Seen s = seen;
		return state == State.ON && s.w > s.h && (PhoneView.open() ? full : s.plays);
	}

	/** Every frame of the game while the browser is there. */
	static void tick() {
		if (browser == null) return;
		long now = System.currentTimeMillis();
		boolean here = PhoneUi.app == PhoneUi.App.TUBE && PhoneView.visible();
		if (here) used = now;
		else if (now - used > REST) {
			close();
			return;
		}
		if (seen.w <= seen.h) full = false;
		boolean wide = PhoneUi.wide();
		if (wide != lying) {
			lying = wide;
			shape(browser, wide);
		}
		if (now - looked > 600) {
			looked = now;
			Browser b = browser;
			float loud = Minecraft.getInstance().options.getSoundSourceVolume(SoundSource.MASTER);
			b.js(LOOK.formatted(String.format(java.util.Locale.ROOT, "%.3f", Math.clamp(loud, 0, 1)))).thenAccept(r -> {
				JsonObject v = r.getAsJsonObject("result");
				if (v == null || !v.has("value")) return;
				Seen s = GSON.fromJson(v.get("value").getAsString(), Seen.class);
				if (s.w != seen.w || s.h != seen.h || s.plays != seen.plays) PhoneUi.dirty();
				seen = s;
			});
		}
	}

	/** The app on the screen of the phone. */
	static void draw(Ui ui) {
		if (state != State.ON || PICTURE.w == 0) {
			ui.rect(0, 0, 160, 320, 0xFF0F0F0F);
			BufferedImage face = Pictures.own("app/batixven");
			if (face != null) ui.app("batixven", face, 60, 110, 40, 10);
			ui.center(PhoneUi.tr(state == State.FAILED ? "tube.failed" : "tube.opening"), 80, 164, 2.2, 0xFFFFFFFF);
			if (state == State.FAILED && PhoneUi.button(PhoneUi.tr("tube.outside"), 80, 190, 116, PhoneUi.accent())) outside();
			return;
		}
		if (shownWide) ui.quad(PICTURE.id, 0, 0, 160, 320, 0, 0, 1, 1);
		else {
			ui.rect(0, 0, 160, 320, 0xFF0F0F0F);
			ui.quad(PICTURE.id, 0, TOP, 160, HIGH, 0, 0, 1, 1);
		}
		boolean button = seen.w > seen.h && PhoneView.open() && (!shownWide || ui.hover(110, 230, 50, 90));
		if (button && ui.roundButton("wide", shownWide ? 146 : 144, shownWide ? 304 : 290, 9, 0xB0202020, 0xFFFFFFFF)) {
			full = !full;
			return;
		}
		boolean in = shownWide || ui.mouseY >= TOP && ui.mouseY < TOP + HIGH;
		if (ui.click && in) {
			mouse(ui, "mousePressed");
			pressed = true;
			ui.click = false;
		} else if (pressed && !ui.release) mouse(ui, "mouseMoved");
		if (ui.release && pressed) {
			mouse(ui, "mouseReleased");
			pressed = false;
			looked = System.currentTimeMillis() - 400; // see soon what the click did
		}
		if (ui.wheel != 0 && !shownWide) {
			browser.call("Input.dispatchMouseEvent", Map.of("type", "mouseWheel", "x", x(ui), "y", y(ui), "deltaX", 0, "deltaY", -110 * ui.wheel));
		}
	}

	private static double x(Ui ui) {
		return shownWide ? ui.mouseY / Ui.H * WIDE_W : ui.mouseX * UNIT;
	}

	private static double y(Ui ui) {
		return shownWide ? (1 - ui.mouseX / Ui.W) * WIDE_H : (ui.mouseY - TOP) * UNIT;
	}

	private static void mouse(Ui ui, String type) {
		browser.call("Input.dispatchMouseEvent", Map.of("type", type, "x", x(ui), "y", y(ui), "button", type.equals("mouseMoved") ? "none" : "left", "clickCount", type.equals("mouseMoved") ? 0 : 1));
	}

	/** True when the pictures of the page fill the whole screen. */
	static boolean covers() {
		return state == State.ON && shownWide;
	}

	static boolean typing() {
		return state == State.ON && seen.types;
	}

	static void type(String s) {
		if (browser != null) browser.call("Input.insertText", Map.of("text", s));
	}

	static void key(String name, int code) {
		if (browser == null) return;
		for (String type : new String[] {"rawKeyDown", "char", "keyUp"}) {
			if (type.equals("char") && code != 13) continue;
			browser.call("Input.dispatchKeyEvent", Map.of("type", type, "key", name, "code", name, "windowsVirtualKeyCode", code, "text", type.equals("char") ? "\r" : ""));
		}
	}

	/** To the page before; false on the channel itself. */
	static boolean back() {
		if (state != State.ON) return false;
		if (full) {
			full = false;
			return true;
		}
		String url = seen.url.toLowerCase(java.util.Locale.ROOT);
		if (url.isEmpty() || url.startsWith(CHANNEL) || url.equals("about:blank")) return false;
		browser.js("history.back()");
		looked = System.currentTimeMillis() - 300;
		return true;
	}

	static void pause() {
		full = false;
		if (browser != null) browser.js("document.querySelectorAll('video').forEach(v=>v.pause())");
	}

	static void close() {
		Browser b = browser;
		browser = null;
		if (state == State.ON) state = State.OFF;
		seen = new Seen();
		full = lying = shownWide = pressed = false;
		PICTURE.hide();
		if (b != null) b.end();
	}
}
