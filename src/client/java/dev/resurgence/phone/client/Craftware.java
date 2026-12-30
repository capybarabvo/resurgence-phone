package dev.resurgence.phone.client;

import static dev.resurgence.phone.client.PhoneUi.*;

import com.google.gson.JsonObject;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** The browser of the phone. What is not an address is searched with Google, or with Bing for who has chosen it. */
final class Craftware extends Page {
	static final Craftware PAGE = new Craftware();
	private static final String LOGO = "Resurgence";
	private static final int[] COLORS = {0xFF7A4FE0, 0xFF2BA7A0, 0xFFE8743B, 0xFFD6457A};

	/** The first screen, that has no page; and if the player writes in the bar above a page. */
	private static boolean home = true, bar;
	static String draft = "";
	/** The last address that was opened, and the last words that were searched. */
	private static String last = "", words = "";

	private Craftware() {
		super("craftware", App.WEB, 2.25, true);
	}

	@Override
	String icon() {
		return "craftware";
	}

	@Override
	String script() {
		return "0";
	}

	@Override
	String look() {
		return """
				(()=>{document.querySelectorAll('video,audio').forEach(m=>{m.volume=%s});let a=document.activeElement;while(a&&a.shadowRoot&&a.shadowRoot.activeElement)a=a.shadowRoot.activeElement;
				return JSON.stringify({url:location.href,asks:location.pathname.startsWith('/sorry/')&&/\\.google\\./.test(location.hostname)?'google':window._cf_chl_opt?'site':'',types:!!a&&(a.isContentEditable||a.tagName==='TEXTAREA'||a.tagName==='IFRAME'||a.tagName==='INPUT'&&!/^(button|submit|reset|checkbox|radio|range|color|file|image)$/.test(a.type))})})()""".formatted(loud());
	}

	@Override
	void saw(JsonObject o) {
		// a page that only asks is not the one that the player wanted: opened again it would ask once more
		if (url().startsWith("http") && text("asks").isEmpty()) last = url();
	}

	/** Where these words lead: an address when they look like one, or else a search. */
	static String address(String s) {
		s = s.strip();
		if (s.matches("(?i)https?://[^\\s/]+(/\\S*)?")) return s;
		if (s.matches("(?i)([\\p{L}\\p{N}-]+\\.)+\\p{L}{2,}(:\\d{1,5})?([/?#]\\S*)?")) return "https://" + s;
		return search(s);
	}

	private static String search(String s) {
		return (Store.settings.bing ? "https://www.bing.com/search?q=" : "https://www.google.com/search?q=") + URLEncoder.encode(s, StandardCharsets.UTF_8);
	}

	@Override
	String there() {
		return "web.there";
	}

	static void enter() {
		if (!home && !bar) {
			PAGE.key("Enter", 13);
			return;
		}
		if (draft.isBlank()) return;
		words = draft.strip();
		home = bar = false;
		last = address(draft);
		draft = "";
		PAGE.open(last);
		dirty();
	}

	/** The player writes in the bar, not in the page. */
	static boolean writes() {
		return home || bar;
	}

	static boolean back() {
		if (bar) {
			bar = false;
			draft = "";
			return true;
		}
		if (home) return false;
		if (PAGE.state == State.ON) PAGE.before(Craftware::first);
		else first();
		return true;
	}

	/** To the first screen; the page before is left. */
	private static void first() {
		home = true;
		bar = false;
		draft = "";
		PAGE.close();
		dirty();
	}

	/** Another app is opened. */
	static void leave() {
		PAGE.js("document.querySelectorAll('video,audio').forEach(m=>m.pause())");
	}

	private static String host(String url) {
		try {
			String h = URI.create(url).getHost();
			return h == null ? "" : h.replaceFirst("^www\\.", "");
		} catch (IllegalArgumentException e) {
			return "";
		}
	}

	private static void field(double x, double y, double w, double h, double size) {
		ui.round(x, y, w, h, h / 2, FIELD);
		ui.icon("search", x + h / 2 + 1, y + h / 2, size * 1.1, DIM);
		double at = x + h, room = w - h - 8;
		String shown = draft;
		while (ui.width(shown, size) > room) shown = shown.substring(shown.offsetByCodePoints(0, 1));
		ui.text(shown.isEmpty() ? ui.trim(tr("web.search"), room, size) : shown, at, y + h / 2 - size * 1.25, size, shown.isEmpty() ? DIM : INK);
		if (System.currentTimeMillis() / 500 % 2 == 0) ui.rect(at + (shown.isEmpty() ? 0 : ui.width(shown, size)), y + h / 2 - size * 1.7, 0.7, size * 3.4, accent());
	}

	static void draw() {
		ui.fill(BASE);
		double mid = ui.w / 2;
		if (home) {
			double y = ui.lie ? 44 : 100, x = mid - ui.width(LOGO, 8.5) / 2;
			for (int i = 0; i < LOGO.length(); i++) ui.text(LOGO.substring(i, i + 1), x + ui.width(LOGO.substring(0, i), 8.5), y, 8.5, COLORS[i % COLORS.length]);
			field(mid - 70, y + 32, 140, 20, 2.4);
			if (!draft.isBlank() && button(tr("web.go"), mid, y + 68, 70, accent())) enter();
			else if (draft.isBlank() && button(tr(Store.settings.bing ? "web.bing" : "web.google"), mid, y + 68, 90, 0xFF3A3C44)) {
				Store.settings.bing = !Store.settings.bing;
				Store.saveSettings();
			}
			return;
		}
		double top = 18, left = ui.lie ? 24 : 0;
		if (ui.roundButton("home", left + 11, top + 8, 7, FIELD, INK)) {
			first();
			return;
		}
		if (ui.roundButton("turn", ui.w - left - 11, top + 8, 7, FIELD, INK)) {
			PAGE.open(last);
			return;
		}
		if (PAGE.state == State.ON && ui.roundButton("wide", ui.w - left - 28, top + 8, 7, FIELD, INK)) {
			PAGE.signIn(last);
			return;
		}
		double bx = left + 21, bw = ui.w - left * 2 - 59;
		if (bar) field(bx, top, bw, 16, 2.1);
		else {
			ui.round(bx, top, bw, 16, 8, FIELD);
			ui.icon(last.startsWith("https:") ? "lock" : "search", bx + 9, top + 8, 2, DIM);
			// the address of the page, but for a search its words
			boolean search = host(last).matches("(google|bing)\\..*") && last.contains("/search");
			ui.text(ui.trim(search && !words.isEmpty() ? LOGO + ": " + words : host(last), bw - 24, 2.1), bx + 17, top + 5.4, 2.1, INK);
			if (ui.clicked(bx, top, bw, 16)) {
				bar = true;
				draft = "";
			}
		}
		double y = top + 19, h = (ui.lie ? ui.h - 12 : 306) - y;
		String asks = PAGE.state == State.ON ? PAGE.text("asks") : "";
		if (!asks.isEmpty()) {
			h -= 34;
			List<String> why = ui.wrap(tr("web.asks"), ui.w - 96, 1.9);
			for (int i = 0; i < Math.min(4, why.size()); i++) ui.text(why.get(i), left + 6, y + h + 4 + i * 7.4, 1.9, INK);
			// for a site the button above opens the window, a search has another way
			if (asks.equals("google") && !words.isEmpty() && button(tr("web.other"), ui.w - left - 42, y + h + 17, 76, accent())) {
				Store.settings.bing = true; // it stays, so that Google does not ask at each search
				Store.saveSettings();
				last = search(words);
				PAGE.open(last);
				return;
			}
		}
		if (PAGE.state == State.OFF && PhoneView.visible()) PAGE.open(last); // it was closed while nobody looked
		if (ui.click && ui.hover(ui.left, y, ui.full, h)) bar = false; // the player goes on in the page
		PAGE.draw(ui, ui.left, y, ui.full, h, last);
	}
}
