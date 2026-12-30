package dev.resurgence.phone.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.resurgence.phone.ResurgencePhone;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import org.lwjgl.system.MemoryUtil;

/** A site inside an app of the phone. Its page runs in a browser without a window, as the one of {@link Tube}, with a folder of its own. */
abstract class Page {
	enum State { OFF, STARTING, ON, FAILED, SIGNING }

	/** How long the browser stays open when it has nothing to do. */
	private static final long REST = 60_000;
	/** There are no other windows here: what wants one opens in this page. */
	private static final String ONE_WINDOW = """
			(()=>{if(window.rpW)return;window.rpW=1;window.open=u=>{if(u)location.href=u;return window};
			addEventListener('click',e=>{const a=e.target.closest&&e.target.closest('a[target=_blank],a[target=blank]');if(a)a.target='_self'},true);
			// the list of a menu is a window too, that no picture shows: here it is a part of the page
			addEventListener('mousedown',e=>{const s=e.target.closest&&e.target.closest('select');if(!s||s.multiple||s.size>1||s.disabled)return;e.preventDefault();s.focus();
			const d=document.createElement('div'),l=document.createElement('div');d.style.cssText='position:fixed;inset:0;z-index:2147483647;background:#0008;display:flex;align-items:center;justify-content:center';
			l.style.cssText='background:#fff;color:#111;font:17px sans-serif;border-radius:12px;max-height:80%;width:80%;overflow:auto;text-align:left';
			[...s.options].forEach((o,i)=>{if(o.hidden)return;const r=document.createElement('div'),no=o.disabled||o.parentNode.disabled;r.textContent=o.label;r.style.cssText='padding:12px 16px;border-bottom:1px solid #ddd;'+(no?'color:#999':i===s.selectedIndex?'font-weight:bold':'');
			if(!no)r.onclick=()=>{if(i===s.selectedIndex)return;s.selectedIndex=i;for(const t of ['input','change'])s.dispatchEvent(new Event(t,{bubbles:true}))};l.appendChild(r)});
			d.appendChild(l);d.addEventListener('click',()=>d.remove());document.documentElement.appendChild(d)},true)})()""";

	private final String name;
	private final PhoneUi.App app;
	/** Pixels of the page in a unit of the phone; and if the page is told that it is on a phone. */
	private final double scale;
	private final boolean mobile;
	private final Moving shown;
	private final AtomicReference<Tube.Fresh> fresh = new AtomicReference<>();

	volatile State state = State.OFF;
	private Tube.Browser browser, window;
	/** What the page last said about itself. */
	private volatile JsonObject seen = new JsonObject();
	private double[] box = {0, 16, 160, 290};
	/** What the page was told. */
	private int toldW, toldH, size;
	private boolean blank = true, pressed;
	private long used, ticked, looked, shaped, began;
	private volatile long answered, framed;
	/** Pictures that arrived, for the tests. */
	volatile int pictures;
	/** Only for the worker. */
	private long painted;
	private String before = "";
	/** Cookies that a browser forgets when it closes. For the player it never closed, so they are kept until the game ends, only in memory. */
	private volatile JsonArray kept = new JsonArray();

	Page(String name, PhoneUi.App app, double scale, boolean mobile) {
		this.name = name;
		this.app = app;
		this.scale = scale;
		this.mobile = mobile;
		shown = new Moving("page_" + name);
	}

	/** Runs in each new page before its own code. */
	abstract String script();

	/** Asks the page how it is: an object in JSON with at least "url" and "types". */
	abstract String look();

	/** The answer, on the thread of the game. */
	abstract void saw(JsonObject o);

	/** It goes on while nobody looks. */
	boolean busy() {
		return false;
	}

	final void open(String url) {
		used = System.currentTimeMillis();
		if (state == State.ON) {
			browser.call("Page.navigate", Map.of("url", url));
			looked = 0;
			return;
		}
		if (state == State.STARTING || state == State.SIGNING || !Minecraft.getInstance().isRunning()) return;
		List<Path> found = Tube.places();
		if (found.isEmpty()) {
			state = State.FAILED;
			PhoneUi.toast(PhoneUi.tr("page.none"));
			return;
		}
		state = State.STARTING;
		blank = true;
		toldW = 0;
		Path home = Store.root();
		int w = width(), h = height();
		Thread t = new Thread(() -> start(found.getFirst(), home, url, w, h), "Resurgence Phone " + name);
		t.setDaemon(true);
		t.start();
	}

	private void start(Path exe, Path home, String url, int w, int h) {
		Tube.WORKER.execute(() -> before = "");
		Tube.Browser[] self = {null};
		Tube.Browser b = self[0] = new Tube.Browser(() -> Minecraft.getInstance().execute(() -> gone(self[0])));
		b.painter = p -> picture(b, p);
		try {
			String version = Tube.launch(b, exe, home, name, "--window-size=1000,1000", "--force-device-scale-factor=2", "--disable-background-timer-throttling", "--disable-renderer-backgrounding");
			b.call("Page.enable", Map.of());
			b.call("Browser.setDownloadBehavior", Map.of("behavior", "deny"));
			// for the pages with a form for phones; it still says that this browser has no window
			if (mobile) b.call("Emulation.setUserAgentOverride", Map.of("userAgent", "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) HeadlessChrome/" + version + ".0.0.0 Mobile Safari/537.36"));
			b.call("Page.addScriptToEvaluateOnNewDocument", Map.of("source", ONE_WINDOW));
			b.call("Page.addScriptToEvaluateOnNewDocument", Map.of("source", script()));
			if (!kept.isEmpty()) b.call("Network.setCookies", Map.of("cookies", kept));
			shape(b, w, h, 960);
			b.call("Page.navigate", Map.of("url", url)).get(25, TimeUnit.SECONDS);
			Minecraft.getInstance().execute(() -> {
				browser = b;
				state = State.ON;
				began = answered = used = System.currentTimeMillis();
				PhoneUi.dirty();
			});
		} catch (Exception e) {
			ResurgencePhone.LOG.warn("Cannot open the page of {}", name, e);
			if (b.process != null) b.end();
			else if (b.lock != null) b.unlock();
			state = State.FAILED;
			PhoneUi.dirty();
		}
	}

	private int width() {
		return (int) Math.round(box[2] * scale);
	}

	private int height() {
		return (int) Math.round(box[3] * scale);
	}

	private void shape(Tube.Browser b, int w, int h, int fine) {
		b.call("Page.stopScreencast", Map.of());
		b.call("Emulation.setDeviceMetricsOverride", Map.of("width", w, "height", h, "deviceScaleFactor", 0, "mobile", mobile));
		b.call("Page.startScreencast", Map.of("format", "jpeg", "quality", 82, "maxWidth", fine, "maxHeight", fine));
	}

	/** The worker of the videos. The browser sends the next picture only after the answer to this one. */
	private void picture(Tube.Browser b, JsonObject p) {
		String data = p.get("data").getAsString();
		framed = System.currentTimeMillis();
		if (blank || !data.equals(before)) try {
			before = data;
			Tube.Fresh old = fresh.getAndSet(Tube.decode(b, Base64.getDecoder().decode(data)));
			if (old != null) old.free();
			pictures++;
		} catch (IOException | RuntimeException e) {
			ResurgencePhone.LOG.debug("Picture of the page", e);
		}
		long now = System.nanoTime(), gap = !(PhoneUi.app == app && PhoneView.visible()) ? 500_000_000L : PhoneView.open() ? 16_666_666L : 33_333_333L;
		painted = Math.max(now, painted + gap);
		Tube.WORKER.schedule(() -> b.call("Page.screencastFrameAck", Map.of("sessionId", p.get("sessionId").getAsInt())), painted - now, TimeUnit.NANOSECONDS);
	}

	private void gone(Tube.Browser b) {
		if (b != browser) return;
		boolean soon = System.currentTimeMillis() - began < 10_000;
		close();
		if (soon) state = State.FAILED; // once more would end in the same way
		PhoneUi.dirty();
	}

	/** Every frame of the game: 20 pictures a second, as many as the ticks, are too few for a page that moves. */
	final void show() {
		Tube.Fresh f = fresh.getAndSet(null);
		if (f != null) {
			if (f.from() == browser) {
				if (blank) PhoneUi.dirty();
				blank = false;
				shown.show(MemoryUtil.memAddress(f.pixels()), f.w(), f.h());
			}
			f.free();
		}
	}

	/** Every tick of the game, also in its menus. */
	void tick() {
		Tube.Browser b = browser;
		if (b == null) return;
		long now = System.currentTimeMillis();
		if (now - ticked > 2000) answered = now; // the game stood still, not the page
		ticked = now;
		boolean here = PhoneUi.app == app && PhoneView.visible();
		b.rest(!here);
		if (here || busy()) used = now;
		else if (now - used > REST) {
			close();
			return;
		}
		int high = Minecraft.getInstance().getWindow().getHeight(), fine = !PhoneView.open() || high <= 800 ? 960 : high <= 1200 ? 1280 : 1920;
		// a page that was still loading when it was told sends nothing, or only its first picture: it is told again
		boolean other = shown.h == 0 || Math.abs((double) shown.w / shown.h - (double) width() / height()) > 0.03;
		if (here && (toldW != width() || toldH != height() || size != fine || (blank || other) && now - shaped > 1500 || now - Math.max(framed, shaped) > 3000)) {
			shaped = now;
			toldW = width();
			toldH = height();
			size = fine;
			shape(b, toldW, toldH, fine);
		}
		if (now - answered > 60_000) { // it does not move any more; one that waits for a slow site does not answer either
			ResurgencePhone.LOG.warn("The page of {} does not answer", name);
			boolean soon = now - began < 90_000;
			close();
			b.kill();
			if (soon) state = State.FAILED; // otherwise it opens again when somebody looks
			PhoneUi.dirty();
			return;
		}
		if (now - looked < 600) return;
		looked = now;
		b.js(look()).thenAccept(r -> {
			answered = System.currentTimeMillis();
			JsonObject v = r.getAsJsonObject("result");
			if (v == null || !v.has("value")) return;
			JsonObject o = JsonParser.parseString(v.get("value").getAsString()).getAsJsonObject();
			Minecraft.getInstance().execute(() -> {
				if (b != browser) return;
				if (!o.equals(seen)) PhoneUi.dirty();
				seen = o;
				saw(o);
			});
		});
	}

	/** How loud the page has to be, from 0 to 1, as it is written in a script. */
	static String loud() {
		float loud = Minecraft.getInstance().options.getSoundSourceVolume(SoundSource.MASTER) * Store.settings.media / 100F;
		if (CallClient.active()) loud *= 0.25F; // the friends are heard above it
		return String.format(java.util.Locale.ROOT, "%.3f", Math.clamp(loud, 0, 1));
	}

	final String url() {
		return text("url");
	}

	final String text(String key) {
		JsonElement e = seen.get(key);
		return e == null || e.isJsonNull() ? "" : e.getAsString();
	}

	final boolean is(String key) {
		return state == State.ON && text(key).equals("true");
	}

	final boolean typing() {
		return is("types");
	}

	final void js(String code) {
		if (browser == null) return;
		browser.js(code);
		looked = Math.min(looked, System.currentTimeMillis() - 400); // see soon what it did
	}

	/** The page in this place of the screen, or why it is not there. The button to try again opens "url". */
	final void draw(Ui ui, double x, double y, double w, double h, String url) {
		box = new double[] {x, y, w, h};
		if (state != State.ON || blank) {
			double top = ui.lie ? 40 : 110, mid = ui.w / 2;
			boolean signing = state == State.SIGNING, failed = state == State.FAILED;
			BufferedImage face = Pictures.own("app/" + icon());
			if (face != null) ui.app(icon(), face, mid - 16, top, 32, 8);
			List<String> lines = ui.wrap(PhoneUi.tr(failed ? "tube.failed" : signing ? there() : "page.opening"), 146, 2.2);
			for (int i = 0; i < lines.size(); i++) ui.center(lines.get(i), mid, top + 40 + i * 9, 2.2, PhoneUi.INK);
			double under = top + 52 + lines.size() * 9;
			if (failed && PhoneUi.button(PhoneUi.tr("tube.again"), mid, under, 116, PhoneUi.accent())) {
				state = State.OFF;
				open(url);
			} else if (signing && window != null && window.process != null && PhoneUi.button(PhoneUi.tr("tube.signed"), mid, under, 116, PhoneUi.accent())) Tube.closeWindow(window.process);
			return;
		}
		double[] at = Ui.whole(shown.w, shown.h, x, y, w, h);
		ui.quad(shown.id, at[0], at[1], at[2], at[3], 0, 0, 1, 1);
		if (ui.click && ui.hover(x, y, w, h)) {
			mouse(ui, "mousePressed");
			pressed = true;
			ui.click = false;
		} else if (pressed && !ui.release) mouse(ui, "mouseMoved");
		if (ui.release && pressed) {
			mouse(ui, "mouseReleased");
			pressed = false;
			looked = System.currentTimeMillis() - 400;
		}
		if (ui.wheel != 0) browser.call("Input.dispatchMouseEvent", Map.of("type", "mouseWheel", "x", (ui.mouseX - x) * scale, "y", (ui.mouseY - y) * scale, "deltaX", 0, "deltaY", -110 * ui.wheel));
	}

	/** What is said while the page is in a window. */
	String there() {
		return "page.signing";
	}

	/** Its picture among the ones of the apps. */
	abstract String icon();

	private void mouse(Ui ui, String type) {
		boolean moves = type.equals("mouseMoved");
		browser.call("Input.dispatchMouseEvent", Map.of("type", type, "x", (ui.mouseX - box[0]) * scale, "y", (ui.mouseY - box[1]) * scale, "button", moves ? "none" : "left", "clickCount", moves ? 0 : 1));
	}

	final void type(String s) {
		if (browser != null) browser.call("Input.insertText", Map.of("text", s));
	}

	final void key(String key, int code) {
		if (browser != null) Tube.press(browser, key, code);
	}

	/** To the page before; "first" runs, on the thread of the game, when this is the first one. */
	final void before(Runnable first) {
		Tube.Browser b = browser;
		if (b == null) return;
		b.call("Page.getNavigationHistory", Map.of()).thenAccept(h -> {
			int at = h.has("currentIndex") ? h.get("currentIndex").getAsInt() : 0;
			// the very first is the empty page of the start
			if (at > 1) b.call("Page.navigateToHistoryEntry", Map.of("entryId", h.getAsJsonArray("entries").get(at - 1).getAsJsonObject().get("id").getAsInt()));
			else Minecraft.getInstance().execute(first);
		});
		looked = System.currentTimeMillis() - 300;
	}

	/** The account is entered in a normal window of the same browser; see {@link Tube#account}. */
	final void signIn(String url) {
		close();
		state = State.SIGNING;
		window = Tube.account(name, url, () -> {
			window = null;
			state = State.OFF;
			PhoneUi.dirty();
		});
		PhoneUi.dirty();
	}

	final void close() {
		Tube.Browser b = browser;
		browser = null;
		if (state == State.ON) state = State.OFF;
		seen = new JsonObject();
		blank = true;
		pressed = false;
		if (b != null) b.call("Network.getAllCookies", Map.of()).orTimeout(1, TimeUnit.SECONDS).whenComplete((c, e) -> {
			if (e == null && c.has("cookies")) kept = passing(c.getAsJsonArray("cookies"));
			b.end();
		});
	}

	/** The ones without an end, as the browser takes them back. */
	static JsonArray passing(JsonArray cookies) {
		JsonArray out = new JsonArray();
		for (JsonElement e : cookies) {
			JsonObject c = e.getAsJsonObject().deepCopy();
			if (!c.get("session").getAsBoolean()) continue;
			for (String k : new String[] {"expires", "size", "session"}) c.remove(k);
			out.add(c);
		}
		return out;
	}

	/** The game ends: nothing may stay behind. */
	final void stop() {
		Tube.Browser b = browser;
		close();
		if (b != null) b.finish();
	}
}
