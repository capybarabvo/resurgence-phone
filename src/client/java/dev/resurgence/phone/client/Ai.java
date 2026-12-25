package dev.resurgence.phone.client;

import static dev.resurgence.phone.client.PhoneUi.*;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import dev.resurgence.phone.ResurgencePhone;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.BreakIterator;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;

/**
 * Questions in writing, answers in writing and aloud. The bridge passes them to the model; nobody keeps them, and they are
 * gone here too when the game closes. The voice is one of the browser that is on the computer, in a page without a window.
 */
final class Ai {
	private Ai() {}

	static final int MAX = 500;
	/** What the model is told of the conversation: the last lines, at most this many letters. */
	private static final int LINES = 10, LETTERS = 6000;
	private static final long REST = 60_000;
	private static final Gson GSON = new Gson();

	record Line(boolean mine, String text) {}
	/** A voice of the browser: its name, and the language, as "it-IT". */
	record Voice(String name, String lang) {}

	static String draft = "";
	private static final List<Line> talk = new ArrayList<>();
	private static boolean waits;
	/** Changes when the conversation starts again: an answer to the old one is not wanted. */
	private static int round;
	private static HttpClient http;

	// ---- the questions ----

	static void enter() {
		String q = draft.strip();
		if (q.isEmpty() || waits) return;
		if (!Account.known()) {
			toast(tr("ai.account"));
			return;
		}
		hush();
		draft = "";
		talk.add(new Line(true, q));
		waits = true;
		scroll = 0;
		dirty();
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(Bridge.base() + "/v3/ask")).timeout(Duration.ofSeconds(90))
				.POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(Map.of("lang", lang(), "now", LocalDateTime.now().withNano(0).toString(), "talk", recent()))));
		Account.sign(b);
		int mine = round;
		if (Store.settings.aiSpeaks) wake(); // the voice needs a moment to start
		if (http == null) http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
		http.sendAsync(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).handle((r, e) -> {
			if (e != null) ResurgencePhone.LOG.warn("The AI does not answer", e);
			Minecraft.getInstance().execute(() -> {
				if (mine != round) return;
				waits = false;
				int code = r == null ? 0 : r.statusCode();
				if (code == 200 && !r.body().isBlank()) {
					String text = plain(r.body());
					talk.add(new Line(false, text));
					if (Store.settings.aiSpeaks) say(text);
				} else {
					// the question goes back where it was written
					talk.removeLast();
					if (draft.isEmpty()) draft = q;
					toast(tr(code == 429 ? "ai.enough" : code == 503 ? "ai.tired" : "ai.failed"));
				}
				scroll = 0;
				dirty();
			});
			return null;
		});
	}

	private static List<Line> recent() {
		int from = talk.size(), letters = 0;
		while (from > 0 && talk.size() - from < LINES && (letters += talk.get(from - 1).text.length()) <= LETTERS) from--;
		return List.copyOf(talk.subList(from, talk.size()));
	}

	/** The phone has no bold letters or titles, and the voice would read their signs. */
	static String plain(String s) {
		return s.replace("\r", "").replaceAll("(?m)^\\s*#{1,6}\\s+", "").replaceAll("\\*\\*|__|`+", "").replaceAll("(?m)^\\s*[*-]\\s+", "• ").replaceAll("\\[([^\\]\\n]+)\\]\\((https?://[^)\\s]+)\\)", "$1").replaceAll("\\n{3,}", "\n\n").strip();
	}

	private static String lang() {
		return Minecraft.getInstance().getLanguageManager().getSelected().split("_")[0].replaceAll("[^a-z]", "");
	}

	// ---- the voice ----

	private static Tube.Browser browser;
	private static boolean starting, speaking;
	private static String next = "";
	private static long used, asked, counted, began;
	static List<Voice> voices = List.of();
	static final int[] TONES = {60, 80, 100, 125, 150}, SPEEDS = {80, 100, 120, 140};

	private static final String VOICES = "JSON.stringify(speechSynthesis.getVoices().map(v=>({name:v.name,lang:v.lang.replace('_','-')})))";

	private static List<Voice> voices(JsonObject answer) {
		JsonObject r = answer.getAsJsonObject("result");
		return r == null || !r.has("value") ? List.of() : List.of(GSON.fromJson(r.get("value").getAsString(), Voice[].class));
	}

	/** Opens the page with the voices, if it is not there. */
	static void wake() {
		used = System.currentTimeMillis();
		if (browser != null || starting || !Minecraft.getInstance().isRunning()) return;
		var found = Tube.places();
		if (found.isEmpty()) {
			toast(tr("ai.mute"));
			return;
		}
		starting = true;
		var home = Store.root();
		Thread t = new Thread(() -> {
			Tube.Browser[] self = {null};
			Tube.Browser b = self[0] = new Tube.Browser(() -> Minecraft.getInstance().execute(() -> {
				if (self[0] == browser) close();
			}));
			List<Voice> all = List.of();
			boolean ok = false;
			try {
				Tube.launch(b, found.getFirst(), home, "voice", "--disable-gpu", "--disable-background-timer-throttling", "--disable-renderer-backgrounding");
				// they come in two or three groups: until nothing has changed for a second
				for (int i = 0, same = 0; i < 80 && same < 20; i++) {
					List<Voice> now = voices(b.js(VOICES).get(5, TimeUnit.SECONDS));
					same = now.isEmpty() || !now.equals(all) ? 0 : same + 1;
					all = now;
					Thread.sleep(50);
				}
				ok = !all.isEmpty();
			} catch (Exception e) {
				ResurgencePhone.LOG.warn("No voice for the AI", e);
			}
			if (!ok) {
				if (b.process != null) b.end();
				else if (b.lock != null) b.unlock();
			}
			boolean good = ok;
			List<Voice> known = all;
			Minecraft.getInstance().execute(() -> {
				starting = false;
				if (!good) {
					next = "";
					toast(tr("ai.mute"));
					return;
				}
				browser = b;
				voices = known;
				used = began = System.currentTimeMillis();
				if (!next.isEmpty()) say(next);
				dirty();
			});
		}, "Resurgence Phone voice");
		t.setDaemon(true);
		t.start();
	}

	/** The chosen voice, or the first one of the language of the game. */
	static Voice voice() {
		for (Voice v : voices) if (v.name.equals(Store.settings.aiVoice)) return v;
		String lang = lang();
		for (Voice v : voices) if (v.lang.startsWith(lang)) return v;
		return voices.isEmpty() ? null : voices.getFirst();
	}

	static void say(String text) {
		next = text;
		wake();
		if (browser == null) return;
		next = "";
		Voice v = voice();
		float loud = Float.parseFloat(Page.loud());
		// one sentence at a time: the voices of the net stop after a quarter of a minute
		String code = "(()=>{const S=speechSynthesis,v=S.getVoices().find(v=>v.name===%s);S.cancel();for(const t of %s){const u=new SpeechSynthesisUtterance(t);if(v){u.voice=v;u.lang=v.lang}u.volume=%s;u.pitch=%s;u.rate=%s;S.speak(u)}})()"
				.formatted(GSON.toJson(v == null ? "" : v.name), GSON.toJson(sentences(text)), loud, Store.settings.aiTone / 100F, Store.settings.aiSpeed / 100F);
		browser.js(code);
		speaking = true;
		asked = used = System.currentTimeMillis();
		dirty();
	}

	static List<String> sentences(String text) {
		List<String> out = new ArrayList<>();
		BreakIterator cut = BreakIterator.getSentenceInstance(Locale.ROOT);
		for (String line : text.split("\n")) {
			cut.setText(line);
			for (int a = cut.first(), b = cut.next(); b != BreakIterator.DONE; a = b, b = cut.next()) {
				String s = line.substring(a, b).replace("•", "").strip();
				while (s.length() > 180) { // at a space
					int at = s.lastIndexOf(' ', 180);
					if (at < 60) at = s.offsetByCodePoints(0, s.codePointCount(0, 180));
					out.add(s.substring(0, at));
					s = s.substring(at).strip();
				}
				if (!s.isEmpty()) out.add(s);
			}
		}
		return out;
	}

	static void hush() {
		next = "";
		speaking = false;
		if (browser != null) browser.js("speechSynthesis.cancel()");
		dirty();
	}

	static boolean speaking() {
		return speaking;
	}

	static void tick() {
		Tube.Browser b = browser;
		if (b == null) return;
		long now = System.currentTimeMillis();
		// the ones of the net come some seconds after the ones of the computer
		if (now - counted > 1500 && (app == App.VOICE || now - began < 15_000)) {
			counted = now;
			b.js(VOICES).thenAccept(r -> {
				List<Voice> all = voices(r);
				Minecraft.getInstance().execute(() -> {
					if (b != browser || all.isEmpty() || all.equals(voices)) return;
					voices = all;
					dirty();
				});
			});
		}
		if (speaking) {
			used = now;
			if (now - asked < 700) return;
			asked = now;
			b.js("speechSynthesis.speaking||speechSynthesis.pending").thenAccept(r -> {
				JsonObject v = r.getAsJsonObject("result");
				if (v != null && v.has("value") && !v.get("value").getAsBoolean()) Minecraft.getInstance().execute(() -> {
					if (b == browser) speaking = false;
					dirty();
				});
			});
		} else if (app != App.VOICE && now - used > REST) close();
	}

	static void close() {
		Tube.Browser b = browser;
		browser = null;
		speaking = false;
		if (b != null) b.end();
	}

	static void stop() {
		Tube.Browser b = browser;
		close();
		if (b != null) b.finish();
	}

	// ---- the screens ----

	static boolean animated() {
		return app == App.AI;
	}

	static void draw() {
		ui.fill(BASE);
		title(tr("app.ai"), true);
		if (!talk.isEmpty() && ui.roundButton("trash", ui.w - 54, 30, 8, FIELD, INK)) {
			hush();
			talk.clear();
			waits = false;
			round++;
			scroll = 0;
			return;
		}
		if (ui.roundButton("gear", ui.w - 34, 30, 8, FIELD, INK)) {
			voiceBack = App.AI;
			go(App.VOICE);
			return;
		}
		if (ui.roundButton(Store.settings.aiSpeaks ? "speaker" : "speakeroff", ui.w - 14, 30, 8, speaking ? accent() : FIELD, speaking ? WHITE : INK)) {
			if (speaking) hush();
			else {
				Store.settings.aiSpeaks = !Store.settings.aiSpeaks;
				Store.saveSettings();
				toast(tr(Store.settings.aiSpeaks ? "ai.aloud" : "ai.silent"));
			}
		}
		double bottom = low(276), seen = bottom - 43, wide = ui.w - 50, total = waits ? 24 : 8;
		List<List<String>> rows = new ArrayList<>();
		for (Line l : talk) {
			List<String> r = new ArrayList<>();
			for (String part : l.text.split("\n", -1)) r.addAll(part.isEmpty() ? List.of("") : ui.wrap(part, wide, 2));
			rows.add(r);
			total += r.size() * 8 + 11;
		}
		scroll = Math.clamp(scroll + ui.wheel * 16, 0, Math.max(0, total - seen));
		if (talk.isEmpty()) {
			ui.icon("spark", ui.w / 2, ui.lie ? 62 : 110, 9, accent());
			List<String> hello = ui.wrap(tr("ai.hello"), 130, 2.3);
			for (int i = 0; i < hello.size(); i++) ui.center(hello.get(i), ui.w / 2, (ui.lie ? 82 : 134) + i * 9, 2.3, DIM);
		}
		ui.clip(ui.left, 43, ui.full, seen);
		double y = total < seen ? 47 : bottom - total + scroll + 4;
		for (int i = 0; i < rows.size(); i++) {
			boolean mine = talk.get(i).mine;
			List<String> r = rows.get(i);
			double w = r.stream().mapToDouble(s -> ui.width(s, 2)).max().orElse(0) + 14, h = r.size() * 8 + 6, x = mine ? ui.w - 8 - w : 8;
			if (y + h > 43 && y < bottom) {
				ui.round(x, y, w, h, 5, mine ? accent() : PANEL);
				for (int k = 0; k < r.size(); k++) if (y + k * 8 > 30 && y + k * 8 < bottom) ui.text(r.get(k), x + 7, y + 4.5 + k * 8, 2, mine ? WHITE : INK);
				// an answer is heard again
				if (!mine && ui.roundButton("play", x + w + 9, Math.clamp(y + h - 7, 50, bottom - 8), 6, FIELD, INK)) say(talk.get(i).text);
			}
			y += h + 5;
		}
		if (waits) for (int i = 0; i < 3; i++) ui.disc(14 + i * 7, y + 7, 1.6 + Math.max(0, Math.sin(System.currentTimeMillis() / 180.0 - i)), DIM);
		ui.unclip();
		double line = low(289);
		ui.round(8, line - 9, ui.w - 36, 18, 9, FIELD);
		String shown = draft;
		while (ui.width(shown, 2.1) > ui.w - 52) shown = shown.substring(shown.offsetByCodePoints(0, 1));
		ui.text(shown.isEmpty() ? tr("ai.write") : shown, 15, line - 3, 2.1, shown.isEmpty() ? DIM : INK);
		if (System.currentTimeMillis() / 500 % 2 == 0) ui.rect(15 + (shown.isEmpty() ? 0 : ui.width(shown, 2.1)), line - 4, 0.7, 7.4, accent());
		if (ui.roundButton("send", ui.w - 16, line, 10, waits ? DIM : accent(), WHITE)) enter();
	}

	static App voiceBack = App.SETTINGS;

	private static int step(int[] all, int now) {
		for (int i = 0; i < all.length; i++) if (all[i] == now) return i;
		return 1;
	}

	/** Which voice, how deep and how fast. Each choice is heard at once. */
	static void voiceScreen() {
		title(tr("set.voice"), true);
		if (voices.isEmpty()) {
			empty("ai.voices");
			return;
		}
		used = System.currentTimeMillis();
		Store.Settings s = Store.settings;
		String lang = lang();
		// the ones of this language first
		List<Voice> all = new ArrayList<>(voices);
		all.sort(java.util.Comparator.comparing(v -> !v.lang.startsWith(lang)));
		boolean changed = false;
		double first = list(43, 298, lines(all.size() + 2) * 30);
		for (int i = 0; i < all.size() + 2; i++) {
			double y = cell(i, first, 30);
			if (y < 9 || y > 298) continue;
			boolean over = ui.hover(8, y, 144, 30);
			ui.round(8, y + 1, 144, 27, 8, over ? FIELD : PANEL);
			if (i < 2) {
				int[] steps = i == 0 ? TONES : SPEEDS;
				int at = step(steps, i == 0 ? s.aiTone : s.aiSpeed);
				ui.text(tr(i == 0 ? "ai.tone" : "ai.speed"), 15, y + 6, 2.2, INK);
				ui.text(tr(i == 0 ? "ai.tone." + at : "ai.speed." + at), 15, y + 16, 2, accent());
				ui.icon("right", 143, y + 14.5, 2, DIM);
				if (ui.clicked(8, y, 144, 30)) {
					int now = steps[(at + 1) % steps.length];
					if (i == 0) s.aiTone = now;
					else s.aiSpeed = now;
					changed = true;
				}
				continue;
			}
			Voice v = all.get(i - 2);
			boolean on = v.equals(voice());
			ui.text(ui.trim(v.name, 118, 2.2), 15, y + 6, 2.2, on ? accent() : INK);
			ui.text(Locale.forLanguageTag(v.lang).getDisplayName(Locale.forLanguageTag(lang)), 15, y + 16, 2, DIM);
			if (on) ui.disc(144, y + 14.5, 3, accent());
			if (ui.clicked(8, y, 144, 30)) {
				s.aiVoice = v.name;
				changed = true;
			}
		}
		ui.unclip();
		if (changed) {
			Store.saveSettings();
			say(tr("ai.sample"));
		}
	}
}
