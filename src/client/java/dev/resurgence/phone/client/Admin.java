package dev.resurgence.phone.client;

import static dev.resurgence.phone.client.PhoneUi.*;

import com.google.gson.Gson;
import dev.resurgence.phone.ResurgencePhone;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;

/**
 * For the one who looks after the bridge: gives back to a player what was lost. It exists only on the computer with the
 * secret file, and the bridge knows only the hash of that secret, so this class is of no use to anybody else.
 */
final class Admin {
	private Admin() {}

	private static final class Player {
		String id, name;
		long time;
		int open, copies;
	}

	private static final class Copy {
		long n, time;
		int size, same;
	}

	private static String secret;
	private static List<Player> players = List.of();
	private static List<Copy> copies = List.of();
	private static Player player;
	private static String asked = "", sure = "", state = "";
	private static long askAt;
	private static HttpClient http;

	static boolean mine() {
		if (secret == null) {
			Path file = Path.of(System.getProperty("user.home"), ".resurgence-phone", "admin.key");
			try {
				secret = Files.isRegularFile(file) ? Files.readString(file).strip() : "";
			} catch (IOException e) {
				secret = "";
			}
		}
		return !secret.isEmpty();
	}

	static void open() {
		InstaUi.draft = "";
		player = null;
		load();
		go(App.ADMIN);
	}

	/** Back to the list; false when it is already there. */
	static boolean back() {
		if (player == null) return false;
		player = null;
		load();
		return true;
	}

	private static void load() {
		asked = InstaUi.draft.strip();
		askAt = 0;
		ask("list?name=" + asked.replaceAll("[^A-Za-z0-9_]", ""), text -> players = List.of(new Gson().fromJson(text, Player[].class)));
	}

	private static void show(Player p) {
		player = p;
		copies = List.of();
		sure = "";
		scroll = 0;
		ask("copies?id=" + p.id, text -> copies = List.of(new Gson().fromJson(text, Copy[].class)));
	}

	private static void ask(String path, Consumer<String> then) {
		String base = Bridge.base();
		// the secret goes only to the bridge of the mod, or to a test on this computer
		if (!base.equals(Bridge.HOME) && !base.startsWith("http://127.0.0.1:")) {
			state = "Il ponte nelle impostazioni non e' il tuo";
			return;
		}
		state = "...";
		if (http == null) http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
		HttpRequest r = HttpRequest.newBuilder(URI.create(base + "/v3/admin/" + path)).timeout(Duration.ofSeconds(12))
				.header("X-Id", Minecraft.getInstance().getUser().getProfileId().toString()).header("X-Admin", secret).build();
		http.sendAsync(r, HttpResponse.BodyHandlers.ofString()).whenComplete((a, e) -> Minecraft.getInstance().execute(() -> {
			state = e != null ? "Ponte non raggiungibile" : a.statusCode() != 200 ? "Il ponte dice no: " + a.statusCode() : "";
			try {
				if (state.isEmpty()) then.accept(a.body());
			} catch (RuntimeException x) {
				ResurgencePhone.LOG.warn("Strange answer to the administrator", x);
				state = "Risposta strana del ponte";
			}
			dirty();
		}));
	}

	private static String day(long time) {
		return Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd/MM/yy HH:mm"));
	}

	/** The second press on the same button does it. */
	private static boolean sure(String what, String text, double cx, double cy, double w, int color) {
		if (!button(sure.equals(what) ? "SICURO?" : text, cx, cy, w, sure.equals(what) ? RED : color)) return false;
		boolean yes = sure.equals(what);
		sure = yes ? "" : what;
		return yes;
	}

	private static void done(String text) {
		toast(text);
		show(player);
	}

	static void draw() {
		title(player == null ? "Admin" : player.name, true);
		ui.right(ui.trim(state, 70, 2), ui.w - 8, 28, 2, RED);
		if (player != null) {
			one();
			return;
		}
		if (!asked.equals(InstaUi.draft.strip())) {
			if (askAt == 0) askAt = System.currentTimeMillis() + 400;
			else if (System.currentTimeMillis() > askAt) load();
			dirtySlow();
		}
		ui.round(8, 42, ui.w - 16, 16, 8, FIELD);
		ui.text(InstaUi.draft.isEmpty() ? "Scrivi il nome del giocatore" : InstaUi.draft, 16, 47, 2, InstaUi.draft.isEmpty() ? DIM : INK);
		double y0 = list(61, 298, lines(players.size()) * 25);
		for (int i = 0; i < players.size(); i++) {
			Player p = players.get(i);
			double y = cell(i, y0, 25);
			ui.round(8, y, 144, 23, 6, PANEL);
			ui.text(ui.trim(p.name, 90, 2.4), 14, y + 4, 2.4, INK);
			ui.text((p.open == 1 ? "senza codice" : "visto " + day(p.time)) + "  copie: " + p.copies, 14, y + 14, 1.9, p.open == 1 ? RED : DIM);
			if (ui.clicked(8, y, 144, 23)) {
				show(p);
				return;
			}
		}
	}

	private static void one() {
		Player p = player;
		ui.text(p.id, 8, 42, 1.7, DIM);
		if (sure("reset", "Azzera codice", 44, 60, 72, accent())) ask("reset?id=" + p.id, t -> done("Codice azzerato: ora ne sceglie uno nuovo"));
		if (sure("unlock", "Togli blocco", 118, 60, 66, FIELD)) ask("unlock?id=" + p.id, t -> done("Puo' riprovare subito"));
		ui.shift(160, -27);
		ui.text("Copie di identita', amici e gruppi:", 8, 74, 2, INK);
		if (copies.isEmpty()) ui.text("nessuna copia per ora", 8, 86, 2, DIM);
		ui.shift(0, 0);
		double y0 = list(ui.lie ? 72 : 84, 298, lines(copies.size()) * 27);
		for (int i = 0; i < copies.size(); i++) {
			Copy c = copies.get(i);
			double y = cell(i, y0, 27);
			ui.round(8, y, 144, 25, 6, PANEL);
			ui.text(day(c.time), 14, y + 4, 2.4, INK);
			ui.text(c.size + " byte, " + (c.same == 1 ? "codice di ora" : "codice VECCHIO"), 14, y + 15, 1.9, c.same == 1 ? DIM : RED);
			if (sure("c" + c.n, "Rimetti", 126, y + 12.5, 46, GREEN)) ask("back?id=" + p.id + "&n=" + c.n, t -> done("Rimessa: la prende al prossimo avvio"));
		}
	}
}
