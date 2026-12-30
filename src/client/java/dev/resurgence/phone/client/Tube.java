package dev.resurgence.phone.client;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.resurgence.phone.ResurgencePhone;
import java.awt.image.BufferedImage;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;

import java.nio.IntBuffer;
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
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/**
 * YouTube inside the phone. The page runs in the Edge or Chrome that is already on the computer, without a
 * window and with a profile of its own; its pictures come here and the clicks go there, through its DevTools socket.
 * The sound is played by the browser itself.
 */
final class Tube {
	private Tube() {}

	/** Signing: the page is in a window of the browser, where the player enters the Google account. */
	enum State { OFF, STARTING, ON, FAILED, SIGNING }

	/** One for each shape of the page, so that the old picture is still whole while the phone turns. */
	private static final Moving[] PICTURES = {new Moving("tube"), new Moving("tube_wide")};
	static final String FRONT = "https://m.youtube.com/";
	/** Size of the page in its own pixels, standing and on its side, and how many of them are in a unit of the phone. */
	private static final int W = 360, H = 652, WIDE_W = 720, WIDE_H = 360;
	static final double TOP = 16, HIGH = 290;
	/** Shortest time between two pictures: 60 a second. And how long the browser stays open when nobody looks. */
	private static final long GAP = 1_000_000_000L / 60, REST = 60_000;
	private static final Gson GSON = new Gson();
	/** Only the video, over the whole page: the browser refuses its own full screen here. */
	private static final String ALONE = "body *{visibility:hidden!important;transform:none!important;contain:none!important;filter:none!important}body{background:#000!important}"
			+ "video{visibility:visible!important;position:fixed!important;left:0!important;top:0!important;width:100vw!important;height:100vh!important;object-fit:contain!important;z-index:2147483647!important;background:#000!important}";
	/**
	 * Stops the videos while the game does not answer, sets quality (1080 lines, with 60 pictures a second when the video
	 * has them) and volume, and tells what is on the page. A video that waits for the network may take a lower quality
	 * after 4 seconds; left alone it can wait for ever, also when the network is back: after 12 the page is loaded again there.
	 */
	private static final String LOOK = """
			(()=>{const now=Date.now(),W=window;if(W.rpO){W.rpO=0;document.querySelectorAll('video').forEach(v=>{if(v.rpP){v.rpP=0;v.play()}})}W.rpT=now;
			if(!W.rpI)W.rpI=setInterval(()=>{if(Date.now()-W.rpT>40000&&!W.rpO){W.rpO=1;document.querySelectorAll('video').forEach(v=>{if(!v.paused){v.rpP=1;v.pause()}})}},3000);
			// the silent previews of the first page are no videos that the player has opened
			const all=/^\\/(watch|shorts|live|embed)/.test(location.pathname)?[...document.querySelectorAll('video')]:[],v=all.find(v=>v.videoWidth&&!v.paused)||all.find(v=>v.videoWidth)||all.find(v=>v.currentSrc),a=document.activeElement,e=document.querySelector('.ytp-error');
			const p=v&&v.closest('.html5-video-player')||document.querySelector('#movie_player'),ad=!!p&&p.classList.contains('ad-showing');
			// an advertisement that came all the same: straight to its end
			if(ad&&v){v.muted=true;if(isFinite(v.duration)&&v.currentTime<v.duration-0.3)v.currentTime=v.duration-0.1;const k=p.querySelector('.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern');if(k)k.click();p.rpA=1}
			else if(v&&p&&p.rpA){p.rpA=0;v.muted=false}
			if(v){if(v.rpS!==v.currentSrc){v.rpS=v.currentSrc;v.rpN=0;if(p&&p.setPlaybackQualityRange&&p.rpQ!==location.href){p.rpQ=location.href;p.rpL=0;p.setPlaybackQualityRange('hd1080','hd1080')}}
			// a page that opens on a video starts silent, and the player says so a moment later: after that the player decides
			if(v.muted&&!ad&&v.rpN<4&&!v.paused){v.rpN++;if(p&&p.unMute)p.unMute();v.muted=false}v.volume=%s}
			let none='';try{none=p.getPlayerResponse().playabilityStatus.status}catch(x){}
			// since when nothing more of the video arrives; a jump to another moment begins again
			const got=v&&v.buffered.length?v.buffered.end(v.buffered.length-1):0;if(!v||v.rpE!==got||Math.abs(v.currentTime-v.rpC)>3)W.rpG=now;if(v){v.rpE=got;v.rpC=v.currentTime}
			const err=!!e&&e.offsetHeight>0,bad=err||!!v&&!v.paused&&!v.ended&&v.readyState<3;
			if(!bad)W.rpW=0;else{W.rpW=W.rpW||now;if(now-W.rpW>4000&&p&&p.setPlaybackQualityRange&&!p.rpL){p.rpL=1;p.setPlaybackQualityRange('tiny','hd1080')}}
			const q=v&&v.getVideoPlaybackQuality?v.getVideoPlaybackQuality():null;
			return JSON.stringify({w:v?v.videoWidth:0,h:v?v.videoHeight:0,plays:!!v&&!v.paused&&!v.ended,at:v&&!ad?v.currentTime:0,err:err,none:none==='ERROR'||none==='UNPLAYABLE'||none==='LOGIN_REQUIRED',stuck:W.rpW?now-W.rpW:0,still:now-W.rpG,lost:q?q.droppedVideoFrames:0,all:q?q.totalVideoFrames:0,
			url:location.href,types:!!a&&(a.tagName==='INPUT'||a.tagName==='TEXTAREA'||a.isContentEditable)})})()""";

	/** Takes the advertisements out of what YouTube answers, before its page reads it. */
	private static final String NO_ADS = """
			(()=>{const W=window;if(W.rpAds)return;W.rpAds=1;const K=['adPlacements','playerAds','adSlots','adBreakHeartbeatParams'];
			const cut=o=>{if(o&&typeof o==='object'){for(const k of K)if(k in o)delete o[k];if(o.playerResponse)cut(o.playerResponse);if(Array.isArray(o))o.forEach(cut)}return o};
			const parse=JSON.parse;JSON.parse=function(){return cut(parse.apply(this,arguments))};
			const json=Response.prototype.json;Response.prototype.json=function(){return json.apply(this,arguments).then(cut)};
			let first;Object.defineProperty(W,'ytInitialPlayerResponse',{configurable:true,get:()=>first,set:v=>{first=cut(v)}});
			const hide=()=>{const s=document.createElement('style');s.textContent='ad-slot-renderer,ytm-promoted-sparkles-web-renderer,ytm-promoted-sparkles-text-search-renderer,ytm-promoted-video-renderer,ytm-companion-ad-renderer,ytm-companion-slot,ytm-paid-content-overlay-renderer,.ytp-ad-overlay-container{display:none!important}';document.documentElement.appendChild(s)};
			if(document.documentElement)hide();else addEventListener('DOMContentLoaded',hide)})()""";

	private static final class Seen {
		int w, h, lost, all;
		boolean plays, types;
		/** The player shows an error; and it is about this video, so another try is of no use. */
		boolean err, none;
		double at;
		/** How long the video has been waiting, and since when nothing more of it has arrived. */
		long stuck, still;
		String url = "";
	}

	/** Where the player was, for a browser that has to start again. */
	static String last = FRONT;
	static double lastAt;

	static volatile State state = State.OFF;
	private static volatile Seen seen = new Seen();
	/** The player asked for the video alone, or put the phone upright while a wide video wanted it on its side. */
	private static boolean full, upright;
	/** What the page was told: if it lies, and if it shows only the video. */
	private static boolean lying, alone;
	/** Longest side of the pictures: as many points as the glass covers on the monitor, fewer in the hand. */
	private static int size = 960;
	/** Lower on a computer that is too slow for it. */
	static int most = 1920;
	/** Shape of the last picture; blank before the first one. */
	private static boolean shownWide, blank = true, pressed;
	/** Pictures that arrived, for the tests, and the time spent with them. */
	static volatile int pictures;
	private static volatile long decodeNanos;
	private static long used, ticked, looked, shaped, began, judged;
	private static int judgedPictures, judgedLost, judgedAll;
	private static long judgedNanos;
	/** The last time the page answered, and the last time a picture came. */
	private static volatile long answered, framed;
	/** Only for the worker: when the last picture was taken, and what it was. */
	private static long painted;
	private static String before = "";

	/** A picture that waits for the next frame of the game; a newer one takes its place. */
	record Fresh(Browser from, ByteBuffer pixels, int w, int h) {
		void free() {
			STBImage.stbi_image_free(pixels);
		}
	}

	private static final AtomicReference<Fresh> FRESH = new AtomicReference<>();
	private static Browser browser;
	static final ScheduledExecutorService WORKER = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "Resurgence Phone video page");
		t.setDaemon(true);
		return t;
	});

	/** One running browser. */
	static final class Browser implements WebSocket.Listener {
		private final Runnable gone;

		Browser(Runnable gone) {
			this.gone = gone;
		}

		Process process;
		FileChannel lock;
		WebSocket socket;
		/** Gets the pictures of the page, on the worker. */
		java.util.function.Consumer<JsonObject> painter = p -> {};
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
				WORKER.execute(() -> painter.accept(p));
			} else if (o.get("method").getAsString().equals("Inspector.targetCrashed")) {
				gone.run(); // the browser is still there, but its page is lost
			} else if (o.get("method").getAsString().equals("Page.javascriptDialogOpening")) {
				// nobody could see the question, and the page waits for the answer
				String kind = o.getAsJsonObject("params").get("type").getAsString();
				call("Page.handleJavaScriptDialog", Map.of("accept", kind.equals("alert") || kind.equals("beforeunload")));
			}
		}

		@Override
		public CompletionStage<?> onClose(WebSocket ws, int code, String why) {
			gone.run();
			return null;
		}

		@Override
		public void onError(WebSocket ws, Throwable e) {
			gone.run();
		}

		private boolean resting;

		/** While nobody looks its window is an icon: the sound goes on, but the page paints nothing. It would cost a whole core for some pages. */
		void rest(boolean on) {
			if (on == resting) return;
			resting = on;
			call("Browser.getWindowForTarget", Map.of()).thenAccept(o -> {
				if (o.has("windowId")) call("Browser.setWindowBounds", Map.of("windowId", o.get("windowId").getAsInt(), "bounds", Map.of("windowState", on ? "minimized" : "normal")));
			});
		}

		/** Asked first: a browser that is killed keeps its folder for minutes. */
		void end() {
			if (socket != null) call("Browser.close", Map.of());
			process.onExit().orTimeout(5, TimeUnit.SECONDS).whenComplete((p, e) -> kill());
		}

		/** The game ends: nothing may stay behind. */
		void finish() {
			try {
				process.waitFor(4, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			kill();
		}

		void kill() {
			process.descendants().forEach(ProcessHandle::destroy);
			process.destroy();
			unlock();
		}

		void unlock() {
			try {
				lock.close();
			} catch (IOException e) {
				ResurgencePhone.LOG.debug("Lock of the browser", e);
			}
		}
	}

	/** Another thread. The browser sends the next picture only after the answer to this one. */
	private static void picture(Browser b, JsonObject p) {
		String data = p.get("data").getAsString();
		framed = System.currentTimeMillis();
		// often nothing has changed: a video has fewer pictures than the browser makes
		if (blank || !data.equals(before)) try {
			before = data;
			long start = System.nanoTime();
			Fresh old = FRESH.getAndSet(decode(b, Base64.getDecoder().decode(data)));
			if (old != null) old.free();
			decodeNanos += System.nanoTime() - start;
			pictures++;
		} catch (IOException | RuntimeException e) {
			ResurgencePhone.LOG.debug("Picture of the page", e);
		}
		// half of them in the hand, none that nobody sees
		long now = System.nanoTime(), gap = !PhoneView.visible() ? GAP * 30 : PhoneView.open() ? GAP : GAP * 2;
		painted = Math.max(now, painted + gap);
		WORKER.schedule(() -> b.call("Page.screencastFrameAck", Map.of("sessionId", p.get("sessionId").getAsInt())), painted - now, TimeUnit.NANOSECONDS);
	}


	/** The decoder of the game: more than twice as fast as the one of Java, that is too slow for 60 of these a second. */
	static Fresh decode(Browser b, byte[] jpeg) throws IOException {
		ByteBuffer in = MemoryUtil.memAlloc(jpeg.length);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			IntBuffer w = stack.mallocInt(1), h = stack.mallocInt(1), c = stack.mallocInt(1);
			ByteBuffer out = STBImage.stbi_load_from_memory(in.put(jpeg).flip(), w, h, c, 4);
			if (out == null) throw new IOException("Broken picture: " + STBImage.stbi_failure_reason());
			return new Fresh(b, out, w.get(0), h.get(0));
		} finally {
			MemoryUtil.memFree(in);
		}
	}

	private static void show() {
		Fresh f = FRESH.getAndSet(null);
		if (f == null) return;
		if (f.from == browser) {
			boolean wide = f.w > f.h;
			if (shownWide != wide || blank) PhoneUi.dirty();
			shownWide = wide;
			blank = false;
			PICTURES[wide ? 1 : 0].show(MemoryUtil.memAddress(f.pixels), f.w, f.h);
		}
		f.free();
	}

	/** The picture that is shown now. */
	static Moving picture() {
		return PICTURES[shownWide ? 1 : 0];
	}

	/** The page has this shape already, or there is none to wait for. */
	static boolean turned(boolean wide) {
		return state != State.ON || blank || shownWide == wide;
	}

	static List<Path> places() {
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

	/** Opens the first page, or goes on where it was. Without a browser that can do this it opens outside of the game. */
	static void open() {
		used = System.currentTimeMillis();
		if (state == State.ON || state == State.STARTING || state == State.SIGNING) return;
		if (!Minecraft.getInstance().isRunning()) return; // the phone is still drawn while the game closes
		List<Path> found = places();
		if (found.isEmpty()) {
			PhoneUi.toast(PhoneUi.tr("tube.none"));
			outside();
			return;
		}
		state = State.STARTING;
		full = upright = lying = alone = false;
		blank = true;
		seen = new Seen();
		Path home = Store.root();
		String page = place();
		Thread t = new Thread(() -> start(found.getFirst(), home, page), "Resurgence Phone browser");
		t.setDaemon(true);
		t.start();
	}

	/** The page where the player was, and the moment of the video. */
	private static String place() {
		if (!last.contains("/watch?") || lastAt < 5) return last;
		return bare(last) + "&t=" + (int) lastAt + "s";
	}

	/** The video without the moment: a page that was loaded again has another one, but it is the same video. */
	static String bare(String url) {
		return url.replaceAll("&t=[^&#]*|#.*", "");
	}

	/**
	 * Google lets nobody enter an account in a page that a program holds. So the same browser opens as a normal window, with
	 * the folder of the phone and nothing attached; when the player closes it the phone goes on, signed in.
	 */
	private static void signIn() {
		close();
		state = State.SIGNING;
		window = account("browser", "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Dm%26next%3D%252F", () -> {
			window = null;
			state = State.OFF; // the app opens it again when somebody looks
			PhoneUi.dirty();
		});
		PhoneUi.dirty();
	}

	/**
	 * After about a minute YouTube sends no more of a video to a browser without a window, also to one that nobody has
	 * changed. A normal window, with the same account and nothing attached, has no such limit: the video goes on there.
	 */
	private static void watch() {
		String url = place().replace("//m.", "//www.");
		close();
		state = State.SIGNING;
		watching = true;
		window = account("browser", "--app=" + url, () -> {
			window = null;
			watching = false;
			state = State.OFF;
			PhoneUi.dirty();
		}, "--window-size=800,520", "--autoplay-policy=no-user-gesture-required");
		PhoneUi.dirty();
	}

	/** The window is for a video, not for an account. */
	private static boolean watching;

	/** Opens this page in such a window, with one of the folders; tells the game when the player has closed it. */
	static Browser account(String name, String url, Runnable closed, String... more) {
		Path home = Store.root();
		Browser w = new Browser(() -> {});
		Thread t = new Thread(() -> {
			try {
				Path dir = folder(w, home, name);
				List<String> line = new ArrayList<>(List.of(places().getFirst().toString(), "--user-data-dir=" + dir.toAbsolutePath(), "--no-first-run", "--no-default-browser-check", "--new-window"));
				line.addAll(List.of(more));
				line.add(url);
				w.process = new ProcessBuilder(line)
						.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
				w.process.waitFor();
			} catch (IOException | InterruptedException e) {
				ResurgencePhone.LOG.warn("Cannot open the window for the account", e);
			}
			if (w.lock != null) w.unlock();
			Minecraft.getInstance().execute(closed);
		}, "Resurgence Phone account window");
		t.setDaemon(true);
		t.start();
		return w;
	}

	/** The window where the player signs in. */
	private static Browser window;

	/** As with its own cross: a browser that is killed would forget who has just signed in. */
	static void closeWindow(Process w) {
		if (!System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win")) {
			w.destroy();
			return;
		}
		try {
			new ProcessBuilder("taskkill", "/PID", Long.toString(w.pid())).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
		} catch (IOException e) {
			ResurgencePhone.LOG.warn("Cannot close the window for the account", e);
		}
	}

	/**
	 * Two games on one computer: each needs a folder of its own. But a folder that this same game is still leaving is waited
	 * for: in another one the player would not be signed in.
	 */
	private static Path folder(Browser b, Path home, String name) throws IOException, InterruptedException {
		long limit = System.currentTimeMillis() + 8000;
		for (int i = 0; i < 4; i++) {
			Path dir = home.resolve(i == 0 ? name : name + i);
			Files.createDirectories(dir);
			FileChannel c = FileChannel.open(dir.resolve("used.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
			try {
				if (c.tryLock() != null) {
					b.lock = c;
					return dir;
				}
			} catch (java.nio.channels.OverlappingFileLockException e) {
				c.close();
				if (System.currentTimeMillis() > limit) throw new IOException("The browser before does not go away");
				Thread.sleep(100);
				i--;
				continue;
			}
			c.close();
		}
		throw new IOException("All the folders are used");
	}

	static void outside() {
		net.minecraft.util.Util.getPlatform().openUri(place().replace("//m.", "//www."));
	}

	private static void start(Path exe, Path home, String where) {
		WORKER.execute(() -> before = "");
		Browser[] self = {null};
		Browser b = self[0] = new Browser(() -> gone(self[0]));
		b.painter = p -> picture(b, p);
		try {
			// on a laptop the slow graphics card is already busy with the window of the game: there a video has half of its pictures
			String version = launch(b, exe, home, "browser", "--window-size=1000,1000", "--force-device-scale-factor=2.6667", "--force_high_performance_gpu");
			b.call("Page.enable", Map.of());
			b.call("Browser.setDownloadBehavior", Map.of("behavior", "deny"));
			b.call("Emulation.setUserAgentOverride", Map.of("userAgent", "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/" + version + ".0.0.0 Mobile Safari/537.36"));
			b.call("Page.addScriptToEvaluateOnNewDocument", Map.of("source", NO_ADS));
			shape(b, false, false);
			b.call("Page.navigate", Map.of("url", where)).get(20, TimeUnit.SECONDS);
			Minecraft.getInstance().execute(() -> {
				browser = b;
				state = State.ON;
				began = judged = answered = framed = System.currentTimeMillis();
				PhoneUi.dirty();
			});
		} catch (Exception e) {
			ResurgencePhone.LOG.warn("Cannot open YouTube in the phone", e);
			if (b.process != null) b.end();
			else if (b.lock != null) b.unlock();
			state = State.FAILED;
			PhoneUi.dirty();
		}
	}

	/** Starts a browser without a window and holds its page. Returns the version. */
	static String launch(Browser b, Path exe, Path home, String name, String... more) throws Exception {
		HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
		Path dir = folder(b, home, name), port = dir.resolve("DevToolsActivePort");
		leftover(http, port);
		Files.deleteIfExists(port);
		List<String> line = new ArrayList<>(List.of(exe.toString(), "--headless=new", "--remote-debugging-port=0", "--user-data-dir=" + dir.toAbsolutePath(), "--no-first-run",
				"--no-default-browser-check", "--disable-extensions", "--disable-sync", "--disk-cache-size=100000000", "--autoplay-policy=no-user-gesture-required", "--hide-scrollbars"));
		line.addAll(List.of(more));
		line.add("about:blank");
		b.process = new ProcessBuilder(line).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
		// the game can end while the browser is still starting, before anybody could close it
		Process started = b.process;
		Runtime.getRuntime().addShutdownHook(new Thread(() -> {
			started.descendants().forEach(ProcessHandle::destroy);
			started.destroy();
		}, "Resurgence Phone browser"));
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
		if (page == null) throw new IOException("The browser has no page");
		String version = JsonParser.parseString(get(http, at + "/json/version")).getAsJsonObject().get("Browser").getAsString().replaceAll(".*/(\\d+).*", "$1");
		b.socket = http.newWebSocketBuilder().buildAsync(URI.create(page), b).get(5, TimeUnit.SECONDS);
		b.call("Inspector.enable", Map.of());
		return version;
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

	/** The page as on a phone that stands or lies, and if there is nothing but the video. */
	private static void shape(Browser b, boolean wide, boolean only) {
		b.call("Page.stopScreencast", Map.of());
		b.js("(()=>{let s=document.getElementById('rp');if(s)s.remove();" + (only ? "s=document.createElement('style');s.id='rp';s.textContent=" + GSON.toJson(ALONE) + ";document.documentElement.appendChild(s)" : "") + "})()");
		b.call("Emulation.setDeviceMetricsOverride", Map.of("width", wide ? WIDE_W : W, "height", wide ? WIDE_H : only ? WIDE_W : H, "deviceScaleFactor", 0, "mobile", true,
				"screenOrientation", Map.of("type", wide ? "landscapePrimary" : "portraitPrimary", "angle", wide ? 90 : 0)));
		b.call("Page.startScreencast", Map.of("format", "jpeg", "quality", size > 960 ? 78 : 65, "maxWidth", size, "maxHeight", size));
	}

	private static void gone(Browser b) {
		Minecraft.getInstance().execute(() -> {
			if (b != browser) return;
			boolean soon = System.currentTimeMillis() - began < 10_000;
			close();
			if (soon) state = State.FAILED; // once more would end in the same way
			PhoneUi.dirty();
		});
	}

	/** True while a wide video wants the phone on its side: always in the hand, with the button when it is raised. */
	static boolean wide() {
		Seen s = seen;
		return state == State.ON && !upright && s.w > s.h && (PhoneView.open() ? full : s.plays);
	}

	/** The key that turns the phone was pressed while it lay: it stays upright until the next video. */
	static void stand() {
		full = false;
		upright = true;
	}

	/** Every frame of the game while the browser is there. */
	static void tick() {
		show();
		if (browser == null) return;
		long now = System.currentTimeMillis();
		boolean here = PhoneUi.app == PhoneUi.App.TUBE && PhoneView.visible();
		if (now - ticked > 2000) answered = framed = now; // the game stood still, not the page
		ticked = now;
		browser.rest(!here && !seen.plays); // YouTube stops a video that is in no window
		if (here) used = now;
		else if (now - used > REST) {
			close();
			return;
		}
		if (seen.w == 0) full = false;
		if (!seen.plays) upright = false;
		// in the hand there are no buttons to press: a video that plays is seen alone
		boolean wide = PhoneUi.wide(), only = seen.w > 0 && (PhoneView.open() ? full : seen.plays && (wide || seen.w < seen.h));
		int high = Minecraft.getInstance().getWindow().getHeight(), fine = !PhoneView.open() || high <= 800 ? 960 : Math.min(most, high <= 1200 ? 1280 : 1920);
		// a page that was still loading when the phone turned sends nothing: it is asked again. The same when no picture comes: the browser can stop at the first one, before the page is there
		if (wide != lying || only != alone || fine != size || (blank || shownWide != wide) && now - shaped > 1500 || (here || seen.plays && seen.stuck == 0) && now - Math.max(framed, shaped) > 3000) {
			shaped = now;
			size = fine;
			lying = wide;
			alone = only;
			shape(browser, wide, only);
		}
		if (now - judged > 4000) judge(now);
		if (now - answered > 12_000 && now - began > 12_000) { // the browser itself does not move any more
			ResurgencePhone.LOG.warn("The page of the video does not answer: the browser starts again");
			Browser b = browser;
			close();
			b.kill();
			if (here) open();
			return;
		}
		if (now - looked > 600) {
			looked = now;
			Browser b = browser;
			float loud = Minecraft.getInstance().options.getSoundSourceVolume(SoundSource.MASTER) * Store.settings.media / 100F;
			b.js(LOOK.formatted(String.format(java.util.Locale.ROOT, "%.3f", Math.clamp(loud, 0, 1)))).thenAccept(r -> {
				JsonObject v = r.getAsJsonObject("result");
				if (v == null || !v.has("value")) return;
				Seen s = GSON.fromJson(v.get("value").getAsString(), Seen.class);
				answered = System.currentTimeMillis();
				if (s.w != seen.w || s.h != seen.h || s.plays != seen.plays) PhoneUi.dirty();
				seen = s;
				Minecraft.getInstance().execute(() -> {
					if (b == browser) follow(s);
				});
			});
		}
	}

	/** What the page said: remembers the place, and helps where the page stays still. */
	private static void follow(Seen s) {
		long now = System.currentTimeMillis();
		boolean account = s.url.startsWith("https://accounts.google.com/");
		// YouTube also passes there by itself for a moment
		asks = account ? asks + 1 : 0;
		if (!bare(s.url).equals(tried) || s.plays && s.stuck == 0 && now - helped > 20_000) {
			tried = bare(s.url);
			tries = 0;
		}
		if (account) {
			if (asks > 1) signIn();
		} else if (s.url.startsWith("chrome-error:") || halted(s.stuck, s.still) || s.err && !s.none) {
			// not from the hand: a window in front of the game is only for who looks at the video
			if (Store.settings.tubeWindow && PhoneView.open() && s.still > 5000 && s.url.contains("/watch?")) {
				watch();
				return;
			}
			// after the first tries it goes on by itself, but seldom
			if (now - helped < (tries >= TRIES ? 30_000 : s.err ? 3000 : 12_000) || tries >= TRIES && s.none) return;
			helped = now;
			tries++;
			ResurgencePhone.LOG.info("The video stopped at {} s, waited {} ms, nothing came for {} ms: loaded again", (int) lastAt, s.stuck, s.still);
			PhoneUi.dirty();
			browser.call("Page.navigate", Map.of("url", place(), "transitionType", "reload"));
		} else if (s.url.matches("https://(m|www)\\.youtube\\.com/.*")) {
			if (!bare(s.url).equals(bare(last)) || s.at > 0) lastAt = s.at;
			last = s.url;
		}
	}

	/** Nothing had arrived for a while when the video ran out: waiting longer is of no use. Otherwise the network is only slow. */
	static boolean halted(long stuck, long still) {
		return stuck > 1000 && still > 5000 || stuck > 6000;
	}

	private static long helped;
	/** How often the page of now was loaded again. After these it is said that YouTube does not want to give the video here. */
	private static final int TRIES = 2;
	static int tries;
	private static int asks;
	private static String tried = "";

	private static boolean refused() {
		return tries >= TRIES && (seen.err || seen.stuck > 6000) && System.currentTimeMillis() - helped > 5000;
	}

	private static boolean shorts() {
		return state == State.ON && seen.url.contains("/shorts/");
	}

	/** To the short after this one, or before. False when there are none on the screen. */
	static boolean next(int way) {
		if (!shorts()) return false;
		key(way > 0 ? "ArrowDown" : "ArrowUp", way > 0 ? 40 : 38);
		looked = System.currentTimeMillis() - 300;
		return true;
	}

	/** Pictures that cost too much, or that the browser cannot make in time, become smaller. */
	private static void judge(long now) {
		int n = pictures - judgedPictures, all = seen.all - judgedAll, lost = seen.lost - judgedLost;
		long nanos = decodeNanos - judgedNanos;
		if (size > 1280 && seen.plays && now - shaped > 5000 && (n > 30 && nanos / n > 13_000_000L || all > 60 && lost * 4 > all)) {
			ResurgencePhone.LOG.info("Smaller pictures for the videos: {} ms each, {} of {} lost", nanos / 1_000_000 / Math.max(1, n), lost, all);
			most = 1280;
		}
		judged = now;
		judgedPictures = pictures;
		judgedNanos = decodeNanos;
		judgedAll = seen.all;
		judgedLost = seen.lost;
	}

	/** The app on the screen of the phone. */
	static void draw(Ui ui) {
		ui.fill(0xFF0F0F0F);
		if (state == State.OFF && PhoneView.visible()) open(); // it was closed while nobody looked
		if (state != State.ON || blank) {
			double y = ui.lie ? 34 : 110, mid = ui.w / 2;
			BufferedImage face = Pictures.own("app/craftube");
			if (face != null) ui.app("craftube", face, mid - 20, y, 40, 10);
			boolean signing = state == State.SIGNING;
			List<String> lines = ui.wrap(PhoneUi.tr(state == State.FAILED ? "tube.failed" : watching ? "tube.watching" : signing ? "tube.signing" : "tube.opening"), 146, 2.2);
			for (int i = 0; i < lines.size(); i++) ui.center(lines.get(i), mid, y + 50 + i * 9, 2.2, 0xFFFFFFFF);
			double under = y + 62 + lines.size() * 9;
			if (state == State.FAILED && PhoneUi.button(PhoneUi.tr("tube.again"), mid, under, 116, PhoneUi.accent())) open();
			else if (state == State.FAILED && PhoneUi.button(PhoneUi.tr("tube.outside"), mid, under + 22, 116, 0xFF3A3C44)) outside();
			else if (signing && window != null && window.process != null && PhoneUi.button(PhoneUi.tr(watching ? "tube.back" : "tube.signed"), mid, under, 116, PhoneUi.accent())) closeWindow(window.process);
			if (watching) always(mid, under + 22);
			return;
		}
		// the page has the shape of the glass when the phone lies, and of the room between the two bars when it stands
		if (ui.lie) box = new double[] {ui.left, 0, ui.full, ui.h};
		else box = alone ? new double[] {0, 0, 160, 320} : new double[] {0, TOP, 160, HIGH};
		Moving m = PICTURES[ui.lie ? 1 : 0];
		if (shownWide != ui.lie && (m.w == 0 || System.currentTimeMillis() - shaped > 1500)) { // the page does not turn
			m = picture();
			box = Ui.whole(m.w, m.h, box[0], box[1], box[2], box[3]);
		}
		ui.quad(m.id, box[0], box[1], box[2], box[3], 0, 0, 1, 1);
		double bx = ui.lie ? ui.w - 8 : 144, by = ui.lie ? ui.h - 14 : 290;
		if (refused() && PhoneView.open()) {
			double mid = ui.w / 2, top = ui.lie ? 40 : 110;
			ui.round(mid - 74, top, 148, 110, 10, 0xF0202226);
			List<String> why = ui.wrap(PhoneUi.tr("tube.refused"), 134, 2.1);
			for (int i = 0; i < why.size(); i++) ui.center(why.get(i), mid, top + 8 + i * 8, 2.1, 0xFFFFFFFF);
			if (PhoneUi.button(PhoneUi.tr("tube.window"), mid, top + 46, 130, PhoneUi.accent())) {
				watch();
				return;
			} else if (PhoneUi.button(PhoneUi.tr("tube.again"), mid, top + 67, 130, 0xFF3A3C44)) {
				tries = 0;
				helped = 0;
			}
			always(mid, top + 88);
			if (ui.hover(mid - 74, top, 148, 110)) return;
		}
		if (!refused() && PhoneView.open() && last.contains("/watch?") && (seen.stuck > 1000 || System.currentTimeMillis() - helped < 8000)
				&& PhoneUi.button(PhoneUi.tr("tube.window"), ui.w / 2, ui.lie ? 24 : 130, 130, PhoneUi.accent())) {
			watch();
			return;
		}
		if (shorts() && PhoneView.open()) {
			double sx = ui.lie ? ui.w - 8 : 16, sy = ui.lie ? 60 : 130;
			if (ui.roundButton("up", sx, sy, 10, 0xB0202020, 0xFFFFFFFF)) {
				next(-1);
				return;
			}
			if (ui.roundButton("down", sx, sy + 26, 10, 0xB0202020, 0xFFFFFFFF)) {
				next(1);
				return;
			}
		}
		// where the page covers the line at the bottom, the way back is here
		if (covers() && PhoneView.open() && (!alone || ui.hover(0, by - 50, 60, 80)) && ui.roundButton("back", ui.lie ? 8 : 16, by, 9, 0xB0202020, 0xFFFFFFFF)) {
			PhoneUi.back();
			return;
		}
		boolean button = seen.w > 0 && PhoneView.open() && (!alone || ui.hover(bx - 40, by - 50, 80, 80));
		if (button && ui.roundButton("wide", bx, by, 9, 0xB0202020, 0xFFFFFFFF)) {
			full = !full;
			upright = false;
			PhoneUi.dirty();
			return;
		}
		if (button && ui.roundButton(Store.settings.media == 0 ? "speakeroff" : "speaker", ui.lie ? bx : 122, ui.lie ? by - 22 : by, 9, 0xB0202020, 0xFFFFFFFF)) {
			PhoneUi.volume(0);
			return;
		}
		boolean in = ui.hover(box[0], box[1], box[2], box[3]);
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
		if (ui.wheel != 0 && shorts()) {
			if (System.currentTimeMillis() - wheeled > 500) next(ui.wheel > 0 ? -1 : 1);
			wheeled = System.currentTimeMillis();
		} else if (ui.wheel != 0 && !alone) {
			browser.call("Input.dispatchMouseEvent", Map.of("type", "mouseWheel", "x", x(ui), "y", y(ui), "deltaX", 0, "deltaY", -110 * ui.wheel));
		}
	}

	/** If a video that YouTube stops goes on in a window by itself. */
	private static void always(double x, double y) {
		if (!PhoneUi.button(PhoneUi.tr(Store.settings.tubeWindow ? "tube.alone" : "tube.asked"), x, y, 130, 0xFF3A3C44)) return;
		Store.settings.tubeWindow = !Store.settings.tubeWindow;
		Store.saveSettings();
	}

	private static long wheeled;

	/** Where the page is on the screen. */
	private static double[] box = {0, TOP, 160, HIGH};

	private static double x(Ui ui) {
		return (ui.mouseX - box[0]) / box[2] * (lying ? WIDE_W : W);
	}

	private static double y(Ui ui) {
		return (ui.mouseY - box[1]) / box[3] * (lying ? WIDE_H : alone ? WIDE_W : H);
	}

	private static void mouse(Ui ui, String type) {
		browser.call("Input.dispatchMouseEvent", Map.of("type", type, "x", x(ui), "y", y(ui), "button", type.equals("mouseMoved") ? "none" : "left", "clickCount", type.equals("mouseMoved") ? 0 : 1));
	}

	/** True when the pictures of the page fill the whole screen. */
	static boolean covers() {
		return state == State.ON && !blank && (alone || PhoneView.lying());
	}

	static boolean typing() {
		return state == State.ON && seen.types;
	}

	static void type(String s) {
		if (browser != null) browser.call("Input.insertText", Map.of("text", s));
	}

	static void key(String name, int code) {
		if (browser != null) press(browser, name, code);
	}

	static void press(Browser b, String name, int code) {
		for (String type : new String[] {"rawKeyDown", "char", "keyUp"}) {
			if (type.equals("char") && code != 13) continue;
			b.call("Input.dispatchKeyEvent", Map.of("type", type, "key", name, "code", name, "windowsVirtualKeyCode", code, "text", type.equals("char") ? "\r" : ""));
		}
	}

	/** To the page before. From the first one to the home page, and from there out of the app: then it is false. */
	static boolean back() {
		if (state != State.ON) return false;
		if (full) {
			full = false;
			return true;
		}
		Browser b = browser;
		if (seen.url.isEmpty() || seen.url.replaceAll("[?#].*", "").equals(FRONT)) return false;
		b.call("Page.getNavigationHistory", Map.of()).thenAccept(h -> {
			int at = h.has("currentIndex") ? h.get("currentIndex").getAsInt() : 0;
			// the first is the empty page of the start
			if (at > 1) b.call("Page.navigateToHistoryEntry", Map.of("entryId", h.getAsJsonArray("entries").get(at - 1).getAsJsonObject().get("id").getAsInt()));
			else b.call("Page.navigate", Map.of("url", FRONT));
		});
		looked = System.currentTimeMillis() - 300;
		return true;
	}

	/** The volume has changed: the page hears it now. */
	static void loud() {
		looked = 0;
	}

	static void pause() {
		full = false;
		if (browser != null) browser.js("document.querySelectorAll('video').forEach(v=>v.pause())");
	}

	/** The game ends: nothing may stay behind. */
	static void stop() {
		Browser b = browser;
		close();
		if (b != null) b.finish();
	}

	/** A video is playing in the phone. */
	static boolean playing() {
		return state == State.ON && seen.plays;
	}

	static void close() {
		Browser b = browser;
		browser = null;
		if (state == State.ON) state = State.OFF;
		seen = new Seen();
		full = upright = lying = alone = pressed = false;
		blank = true;
		if (b != null) b.end();
	}
}
