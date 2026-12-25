package dev.resurgence.phone.client;

import static dev.resurgence.phone.client.PhoneUi.*;

import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** The screens of CrafTunes. */
final class TunesUi {
	private TunesUi() {}

	private enum View { HOME, SEARCH, LIBRARY, SONGS, NOW, QUEUE, SOUND, PICK, NAME }

	private static final int GREEN = 0xFF1FA35A, BOTTOM = 280, ROW = 24;
	private static final String[] GENRES = {"Electronic", "Hip-Hop/Rap", "Pop", "Rock", "Lo-Fi", "House", "R&B/Soul", "Latin", "Metal", "Ambient", "Techno", "Jazz"};
	private static final int[] COLORS = {0xFF5557E0, 0xFFE8743B, 0xFFE0487E, 0xFFB03A3A, 0xFF2BA7A0, 0xFF1F86F5, 0xFF8E6BE8, 0xFFD0901F, 0xFF3A3C44, 0xFF4B8F6A, 0xFF7A4FE0, 0xFF9A6A3A};

	private static View view = View.HOME;
	private static final Deque<View> before = new ArrayDeque<>();
	static String draft = "";
	private static long lookAt;
	private static String looked = "";

	private static List<Tunes.Song> top = List.of(), found = List.of();
	private static List<Tunes.Shelf> shelves = List.of(), foundShelves = List.of();
	private static long asked;
	private static boolean silent;

	/** What the list of songs shows: a list that lives in the library, or one of the catalogue. */
	private static String name = "", about = "";
	private static List<Tunes.Song> songs = List.of();
	private static Tunes.Mix mix;
	private static boolean loading, sure;
	/** Waits for a playlist. */
	private static Tunes.Song picked;
	private static boolean renaming;
	private static int request;

	private static void show(View next) {
		if (view != next) before.push(view);
		view = next;
		top();
	}

	private static void top() {
		sure = false;
		scroll = 0;
		dirty();
	}

	static void opened() {
		if (System.currentTimeMillis() - asked < 600_000 && !top.isEmpty()) return;
		asked = System.currentTimeMillis();
		Tunes.songs("tracks/trending?time=week&limit=30", l -> {
			silent = l == null;
			if (l != null) top = l;
			else asked = 0;
		});
		Tunes.shelves("playlists/trending?limit=20", false, l -> {
			if (l != null) shelves = l;
		});
	}

	/** False when there is nothing before this. */
	static boolean back() {
		if (view == View.HOME && before.isEmpty()) return false;
		view = before.isEmpty() ? View.HOME : before.pop();
		if (view == View.HOME) before.clear();
		draft = view == View.SEARCH ? looked : "";
		top();
		return true;
	}

	static boolean typing() {
		return view == View.SEARCH || view == View.NAME;
	}

	static void write(String s) {
		draft = s;
		if (view == View.SEARCH) lookAt = System.currentTimeMillis() + 450;
	}

	static void enter() {
		if (view == View.SEARCH) lookAt = 1;
		if (view != View.NAME || draft.isBlank()) return;
		if (renaming) mix.name = name = draft.strip();
		else {
			mix = new Tunes.Mix();
			mix.name = draft.strip();
			if (picked != null) mix.songs.add(picked);
			Tunes.state.mixes.addFirst(mix);
			toast(tr(picked != null ? "tunes.added" : "tunes.made"));
		}
		picked = null;
		Tunes.save();
		back();
		if (view == View.PICK) back();
	}

	static void draw() {
		if (lookAt > 0 && System.currentTimeMillis() > lookAt) {
			lookAt = 0;
			search();
		}
		switch (view) {
			case HOME -> home();
			case SEARCH -> searching();
			case LIBRARY -> library();
			case SONGS -> songs();
			case NOW -> now();
			case QUEUE -> queue();
			case SOUND -> sound();
			case PICK -> pick();
			case NAME -> name();
		}
	}

	/** Only while something moves here. */
	static boolean animated() {
		return lookAt > 0 || loading;
	}

	// ---- pieces ----

	private static double bottom() {
		return Tunes.now() == null ? BOTTOM : BOTTOM - 24;
	}

	/** The song of now and the three places of the app, below every list. */
	private static void feet() {
		ui.unclip();
		Tunes.Song s = Tunes.now();
		double foot = low(BOTTOM), w = ui.w;
		ui.rect(ui.left, foot, ui.full, 40, BASE);
		if (s != null) {
			double y = foot - 23;
			ui.round(4, y, w - 8, 22, 6, PANEL);
			art(s.art, 7, y + 3, 16);
			ui.text(ui.trim(s.title, w - 84, 2.1), 28, y + 4.6, 2.1, INK);
			ui.text(ui.trim(s.artist, w - 84, 1.8), 28, y + 13, 1.8, DIM);
			if (Tunes.length > 0) ui.rect(8, y + 21, (w - 16) * Math.clamp(Tunes.pos / Tunes.length, 0, 1), 0.8, GREEN);
			if (ui.roundButton(Tunes.playing ? "pause" : "play", w - 36, y + 11, 8, 0, INK)) Tunes.toggle();
			if (ui.roundButton("skip", w - 16, y + 11, 8, 0, INK)) Tunes.next();
			if (ui.clicked(4, y, w - 52, 22)) show(View.NOW);
		}
		String[] icons = {"home", "search", "list"};
		View[] to = {View.HOME, View.SEARCH, View.LIBRARY};
		for (int i = 0; i < 3; i++) {
			double x = w * (i + 0.5) / 3;
			if (view == to[i]) ui.round(x - 11.5, foot + 2, 23, 17, 8.5, FIELD);
			ui.icon(icons[i], x, foot + 10.5, 3.2, view == to[i] ? GREEN : INK);
			if (ui.clicked(x - w / 6, foot, w / 3, ui.lie ? 18.5 : 22) && view != to[i]) {
				before.clear();
				if (i > 0) before.push(View.HOME);
				view = to[i];
				draft = i == 1 ? looked : "";
				if (i == 2) Tunes.lookForFiles();
				top();
			}
		}
	}

	private static void art(String url, double x, double y, double side) {
		BufferedImage img = Tunes.cover(url);
		if (img != null) ui.cut(img, 0, 0, img.getWidth(), img.getHeight(), x, y, side, side, side * 0.14);
		else {
			ui.round(x, y, side, side, side * 0.14, FIELD);
			ui.icon("note", x + side / 2, y + side / 2, side * 0.2, DIM);
		}
	}

	/** The rows of songs from this height. Returns true when the screen has changed. */
	private static boolean rows(List<Tunes.Song> all, double first) {
		for (int i = 0; i < all.size(); i++) {
			double y = cell(i, first, ROW);
			if (y < 10 || y > low(bottom())) continue;
			Tunes.Song s = all.get(i);
			boolean on = s.equals(Tunes.now());
			if (ui.hover(6, y, 148, ROW)) ui.round(6, y + 1, 148, ROW - 2, 7, HOVER);
			art(s.art, 9, y + 3, 18);
			ui.text(ui.trim(s.title, 86, 2.2), 31, y + 5, 2.2, on ? GREEN : INK);
			ui.text(ui.trim(s.artist + (s.seconds > 0 ? (s.artist.isEmpty() ? "" : "  ") + Video.clock(s.seconds) : ""), 86, 1.8), 31, y + 14, 1.8, DIM);
			ui.icon("heart", 127, y + 12, 2.2, Tunes.liked(s) ? GREEN : LINE | 0x50000000);
			if (ui.clicked(119, y, 16, ROW)) Tunes.like(s);
			ui.icon("plus", 144, y + 12, 2.2, DIM);
			if (ui.clicked(135, y, 18, ROW)) {
				picked = s;
				show(View.PICK);
				return true;
			}
			if (ui.clicked(6, y, 112, ROW)) Tunes.play(all, i);
		}
		ui.shift(0, 0);
		return false;
	}

	private static boolean shelf(Tunes.Shelf s, double y) {
		if (ui.hover(6, y, 148, ROW)) ui.round(6, y + 1, 148, ROW - 2, 7, HOVER);
		art(s.art(), 9, y + 3, 18);
		ui.text(ui.trim(s.name(), 104, 2.2), 31, y + 5, 2.2, INK);
		ui.text(ui.trim(s.about().isEmpty() ? tr("tunes.artist") : tr("tunes.playlist") + "  " + s.about(), 104, 1.8), 31, y + 14, 1.8, DIM);
		ui.icon("right", 146, y + 12, 2, DIM);
		if (!ui.clicked(6, y, 148, ROW)) return false;
		open(s.path(), s.name(), s.about());
		return true;
	}

	private static void open(String path, String title, String who) {
		name = title;
		about = who;
		mix = null;
		songs = List.of();
		loading = true;
		int mine = ++request;
		show(View.SONGS);
		Tunes.songs(path, l -> {
			if (mine != request) return;
			loading = false;
			silent = l == null;
			if (l != null) songs = l;
		});
	}

	private static void open(String title, List<Tunes.Song> list, Tunes.Mix own) {
		request++;
		loading = false;
		name = title;
		about = "";
		songs = list;
		mix = own;
		show(View.SONGS);
	}

	// ---- screens ----

	private static void home() {
		title(tr("app.craftunes"), false);
		if (ui.roundButton("gear", ui.w - 16, 30, 8, FIELD, INK)) {
			show(View.SOUND);
			return;
		}
		int cols = ui.lie ? 6 : 3, lines = (GENRES.length + cols - 1) / cols;
		int n = Math.min(20, top.size());
		double shelfTop = lines * 20 + 18, topTop = shelfTop + lines(shelves.size()) * ROW + 18;
		double y0 = list(42, bottom(), topTop + lines(n) * ROW + 4);
		for (int i = 0; i < GENRES.length; i++) {
			double x = 6 + i % cols * 50, y = y0 + i / cols * 20;
			if (y < 20) continue;
			ui.round(x, y + 1, 47, 17, 6, COLORS[i]);
			ui.center(ui.trim(GENRES[i], 43, 1.9), x + 23.5, y + 7.4, 1.9, WHITE);
			if (ui.clicked(x, y, 47, 19)) {
				open("tracks/trending?time=month&limit=50&genre=" + Tunes.code(GENRES[i]), GENRES[i], "");
				return;
			}
		}
		if (top.isEmpty() && shelves.isEmpty()) {
			ui.center(tr(silent ? "tunes.offline" : "tunes.loading"), ui.w / 2, y0 + shelfTop + 10, 2, DIM);
			if (silent && button(tr("tube.again"), ui.w / 2, y0 + shelfTop + 32, 80, GREEN)) opened();
		}
		if (!shelves.isEmpty()) ui.text(tr("tunes.shelves"), 10, y0 + shelfTop - 11, 2.4, INK);
		for (int i = 0; i < shelves.size(); i++) {
			double y = cell(i, y0 + shelfTop, ROW);
			if (y > 10 && y < low(bottom()) && shelf(shelves.get(i), y)) return;
		}
		ui.shift(0, 0);
		if (n > 0) ui.text(tr("tunes.top"), 10, y0 + topTop - 11, 2.4, INK);
		if (rows(top.subList(0, n), y0 + topTop)) return;
		feet();
	}

	private static void search() {
		String look = draft.strip();
		looked = look;
		int mine = ++request;
		if (look.isEmpty()) {
			found = List.of();
			foundShelves = List.of();
			loading = false;
			return;
		}
		loading = true;
		scroll = 0;
		String q = "query=" + Tunes.code(look);
		Tunes.songs("tracks/search?limit=30&" + q, l -> {
			if (mine != request) return;
			loading = false;
			silent = l == null;
			found = l == null ? List.of() : l;
		});
		Tunes.shelves("users/search?limit=4&" + q, true, people -> Tunes.shelves("playlists/search?limit=4&" + q, false, lists -> {
			if (mine != request) return;
			List<Tunes.Shelf> all = new ArrayList<>(people == null ? List.of() : people);
			if (lists != null) all.addAll(lists);
			foundShelves = all;
		}));
	}

	private static void searching() {
		field(tr("tunes.search"), "search", 20);
		// the files of the player are found too
		String look = looked.toLowerCase(java.util.Locale.ROOT);
		List<Tunes.Song> all = new ArrayList<>();
		if (!look.isEmpty()) for (Tunes.Song s : Tunes.files) if (all.size() < 10 && (s.artist + " " + s.title).toLowerCase(java.util.Locale.ROOT).contains(look)) all.add(s);
		all.addAll(found);
		double y0 = list(43, bottom(), lines(foundShelves.size()) * ROW + lines(all.size()) * ROW + 6);
		if (all.isEmpty() && foundShelves.isEmpty()) ui.center(tr(looked.isEmpty() ? "tunes.hint" : loading ? "tunes.loading" : silent ? "tunes.offline" : "tunes.nothing"), ui.w / 2, ui.lie ? 80 : 130, 2, DIM);
		for (int i = 0; i < foundShelves.size(); i++) {
			double y = cell(i, y0, ROW);
			if (y > 19 && y < low(bottom()) && shelf(foundShelves.get(i), y)) return;
		}
		ui.shift(0, 0);
		if (rows(all, y0 + lines(foundShelves.size()) * ROW)) return;
		feet();
	}

	private static void field(String hint, String icon, double y) {
		ui.round(8, y, ui.w - 16, 18, 8, FIELD);
		ui.icon(icon, 18, y + 9, 2.4, DIM);
		ui.text(draft.isEmpty() ? hint : ui.trim(draft, ui.w - 44, 2), 27, y + 6.4, 2, draft.isEmpty() ? DIM : INK);
	}

	private static boolean place(int i, double first, String icon, int color, String title, String sub) {
		double y = cell(i, first, ROW + 2);
		if (y < 10 || y > low(bottom())) return false;
		if (ui.hover(6, y, 148, ROW)) ui.round(6, y + 1, 148, ROW - 2, 7, HOVER);
		ui.round(9, y + 3, 18, 18, 4, color);
		ui.icon(icon, 18, y + 12, 3.2, WHITE);
		ui.text(ui.trim(title, 104, 2.2), 31, y + 5, 2.2, INK);
		ui.text(ui.trim(sub, 104, 1.8), 31, y + 14, 1.8, DIM);
		return ui.clicked(6, y, 148, ROW);
	}

	private static String many(int n) {
		return tr(n == 1 ? "tunes.one" : "tunes.many", n);
	}

	private static void library() {
		title(tr("tunes.library"), false);
		Tunes.State s = Tunes.state;
		double y0 = list(42, bottom(), lines(s.mixes.size() + 4) * (ROW + 2) + 4);
		if (place(0, y0, "heart", 0xFF7A4FE0, tr("tunes.liked"), many(s.liked.size()))) {
			open(tr("tunes.liked"), s.liked, null);
			return;
		}
		if (place(1, y0, "folder", 0xFF1F86F5, tr("tunes.files"), many(Tunes.files.size()))) {
			open(tr("tunes.files"), Tunes.files, null);
			about = "files";
			return;
		}
		if (place(2, y0, "timer", 0xFF3A3C44, tr("tunes.recent"), many(s.recent.size()))) {
			open(tr("tunes.recent"), List.copyOf(s.recent), null);
			return;
		}
		if (place(3, y0, "plus", GREEN, tr("tunes.new"), tr("tunes.new.hint"))) {
			picked = null;
			renaming = false;
			draft = "";
			show(View.NAME);
			return;
		}
		for (int i = 0; i < s.mixes.size(); i++) {
			Tunes.Mix m = s.mixes.get(i);
			if (place(i + 4, y0, "note", COLORS[Math.floorMod(m.name.hashCode(), COLORS.length)], m.name, many(m.songs.size()))) {
				open(m.name, m.songs, m);
				return;
			}
		}
		ui.shift(0, 0);
		feet();
	}

	private static void songs() {
		title(name, true);
		if (view != View.SONGS) return;
		boolean files = about.equals("files");
		double y0 = list(42, bottom(), 26 + lines(songs.size()) * ROW + 4), mid = ui.w / 2;
		if (!songs.isEmpty()) {
			if (button(tr("tunes.play"), mid - 40, y0 + 11, 74, GREEN)) Tunes.play(songs, 0);
			if (button(tr("tunes.shuffle"), mid + 40, y0 + 11, 74, 0xFF3A3C44)) {
				if (!Tunes.state.shuffle) Tunes.shuffle();
				Tunes.play(songs, (int) (Math.random() * songs.size()));
			}
		} else {
			ui.center(tr(loading ? "tunes.loading" : silent && mix == null && !files ? "tunes.offline" : files ? "tunes.files.none" : "tunes.empty"), mid, ui.lie ? 76 : 120, 2, DIM);
			if (files && button(tr("tunes.files.open"), mid, ui.lie ? 96 : 145, 100, GREEN)) net.minecraft.util.Util.getPlatform().openPath(Tunes.folder());
		}
		if (mix == null) {
			if (rows(songs, y0 + 26)) return;
		} else {
			// in a playlist of the player the last button takes the song out
			for (int i = 0; i < mix.songs.size(); i++) {
				double y = cell(i, y0 + 26, ROW);
				if (y > 10 && y < low(bottom()) && ui.clicked(135, y, 18, ROW)) {
					mix.songs.remove(i);
					Tunes.save();
					break;
				}
			}
			ui.shift(0, 0);
			if (rows(songs, y0 + 26)) return;
			for (int i = 0; i < mix.songs.size(); i++) {
				double y = cell(i, y0 + 26, ROW);
				if (y < 10 || y > low(bottom())) continue;
				ui.round(137, y + 4, 15, 16, 5, BASE);
				ui.icon("cross", 144, y + 12, 1.9, DIM);
			}
			ui.shift(0, 0);
		}
		ui.unclip();
		if (mix != null) {
			if (ui.roundButton("trash", ui.w - 16, 30, 8, sure ? RED : FIELD, INK)) {
				if (sure) {
					Tunes.state.mixes.remove(mix);
					Tunes.save();
					back();
					return;
				}
				sure = true;
				toast(tr("press_again"));
			}
			if (ui.roundButton("gear", ui.w - 36, 30, 8, FIELD, INK)) {
				renaming = true;
				draft = mix.name;
				show(View.NAME);
				return;
			}
		}
		feet();
	}

	private static void name() {
		title(tr(renaming ? "tunes.rename" : "tunes.new"), true);
		if (view != View.NAME) return;
		field(tr("tunes.name"), "note", 52);
		if (button(tr("tunes.save"), ui.w / 2, 90, 90, draft.isBlank() ? 0xFF3A3C44 : GREEN)) enter();
	}

	private static void pick() {
		title(tr("tunes.add"), true);
		if (view != View.PICK || picked == null) return;
		List<Tunes.Mix> all = Tunes.state.mixes;
		double y0 = list(42, bottom(), lines(all.size() + 2) * (ROW + 2) + 4);
		if (place(0, y0, "list", 0xFF1F86F5, tr("tunes.later"), picked.title)) {
			Tunes.add(picked, true);
			picked = null;
			back();
			return;
		}
		if (place(1, y0, "plus", GREEN, tr("tunes.new"), tr("tunes.new.hint"))) {
			renaming = false;
			draft = "";
			show(View.NAME);
			return;
		}
		for (int i = 0; i < all.size(); i++) {
			Tunes.Mix m = all.get(i);
			if (!place(i + 2, y0, m.songs.contains(picked) ? "check" : "note", COLORS[Math.floorMod(m.name.hashCode(), COLORS.length)], m.name, many(m.songs.size()))) continue;
			if (!m.songs.contains(picked)) m.songs.add(picked);
			Tunes.save();
			toast(tr("tunes.added"));
			picked = null;
			back();
			return;
		}
		ui.shift(0, 0);
		feet();
	}

	private static void now() {
		Tunes.Song s = Tunes.now();
		if (s == null) {
			back();
			return;
		}
		boolean lie = ui.lie;
		ui.icon("down", 14, 27, 3, INK);
		if (ui.clicked(4, 17, 22, 20)) {
			back();
			return;
		}
		if (ui.roundButton("list", ui.w - 16, 27, 8, FIELD, INK)) {
			show(View.QUEUE);
			return;
		}
		if (ui.roundButton("gear", ui.w - 36, 27, 8, FIELD, INK)) {
			show(View.SOUND);
			return;
		}
		double side = lie ? 98 : 128;
		art(s.art, lie ? 34 : 16, lie ? 40 : 44, side);
		double x = lie ? 150 : 16, w = lie ? ui.w - 166 : 128, y = lie ? 44 : 184, mid = x + w / 2;
		ui.text(ui.trim(s.title, w - 24, 3), x, y, 3, INK);
		ui.text(ui.trim(s.artist, w - 24, 2.2), x, y + 13, 2.2, DIM);
		if (!s.by.isEmpty() && ui.clicked(x, y + 10, w - 26, 12)) {
			open("users/" + s.by + "/tracks?sort=plays&limit=50", s.artist, "");
			return;
		}
		ui.icon("heart", x + w - 5, y + 6, 3.2, Tunes.liked(s) ? GREEN : LINE | 0x50000000);
		if (ui.clicked(x + w - 14, y - 4, 20, 20)) Tunes.like(s);
		double line = y + 29, part = Tunes.length > 0 ? Math.clamp(Tunes.pos / Tunes.length, 0, 1) : 0;
		ui.round(x, line, w, 2.4, 1.2, FIELD);
		ui.round(x, line, w * part, 2.4, 1.2, GREEN);
		ui.disc(x + w * part, line + 1.2, 3, GREEN);
		ui.text(Video.clock((int) Tunes.pos), x, line + 6, 1.8, DIM);
		ui.right(Tunes.length > 0 ? Video.clock((int) Tunes.length) : "", x + w, line + 6, 1.8, DIM);
		if (ui.clicked(x - 3, line - 6, w + 6, 14)) Tunes.seek((ui.mouseX - x) / w);
		double row = line + 27;
		if (ui.roundButton("shuffle", mid - 54, row, 8, 0, Tunes.state.shuffle ? GREEN : DIM)) Tunes.shuffle();
		if (ui.roundButton("before", mid - 29, row, 10, 0, INK)) Tunes.previous();
		if (ui.roundButton(Tunes.playing ? "pause" : "play", mid, row, 14, GREEN, WHITE)) Tunes.toggle();
		if (ui.roundButton("skip", mid + 29, row, 10, 0, INK)) Tunes.next();
		int again = Tunes.state.repeat;
		if (ui.roundButton("repeat", mid + 54, row, 8, 0, again > 0 ? GREEN : DIM)) {
			Tunes.state.repeat = (again + 1) % 3;
			Tunes.changed();
			toast(tr("tunes.repeat." + Tunes.state.repeat));
		}
		if (again == Tunes.ONE) ui.center("1", mid + 61, row - 7, 1.8, GREEN);
		double end = lie ? row + 18 : 278;
		if (Tunes.waiting && Tunes.playing) ui.center(tr("tunes.loading"), mid, end, 1.9, DIM);
		else if (small(tr("tunes.add"), mid - 46, end - 6, 92)) {
			picked = s;
			show(View.PICK);
		}
	}

	private static boolean small(String text, double x, double y, double w) {
		ui.round(x, y, w, 14, 7, FIELD);
		ui.center(ui.trim(text, w - 6, 2), x + w / 2, y + 4, 2, INK);
		return ui.clicked(x, y, w, 14);
	}

	private static void queue() {
		title(tr("tunes.queue"), true);
		if (view != View.QUEUE) return;
		int from = Math.max(0, Tunes.at), n = Tunes.queue.size() - from;
		double y0 = list(42, bottom(), lines(n) * ROW + 4);
		for (int k = 0; k < n; k++) {
			double y = cell(k, y0, ROW);
			if (y < 10 || y > low(bottom())) continue;
			Tunes.Song s = Tunes.queue.get(from + k);
			if (ui.hover(6, y, 148, ROW)) ui.round(6, y + 1, 148, ROW - 2, 7, HOVER);
			art(s.art, 9, y + 3, 18);
			ui.text(ui.trim(s.title, 98, 2.2), 31, y + 5, 2.2, k == 0 ? GREEN : INK);
			ui.text(ui.trim(k == 0 ? tr("tunes.now") : s.artist, 98, 1.8), 31, y + 14, 1.8, DIM);
			if (k == 0) continue;
			ui.icon("cross", 144, y + 12, 1.9, DIM);
			if (ui.clicked(135, y, 18, ROW)) {
				Tunes.drop(from + k);
				break;
			}
			if (ui.clicked(6, y, 128, ROW)) {
				Tunes.jump(from + k);
				break;
			}
		}
		ui.shift(0, 0);
		feet();
	}

	private static double rows;

	private static boolean set(int i, String key, String value) {
		double y = cell(i, rows, 26);
		ui.round(8, y + 1, 144, 24, 8, ui.hover(8, y, 144, 26) ? FIELD : PANEL);
		ui.text(ui.trim(tr("tunes.set." + key), 132, 2.2), 15, y + 5.5, 2.2, INK);
		ui.text(ui.trim(value, 132, 2), 15, y + 15.4, 2, GREEN);
		return ui.clicked(8, y, 144, 26);
	}

	private static int step(int[] all, int now) {
		for (int v : all) if (v > now) return v;
		return all[0];
	}

	private static final int[] MINUTES = {5, 15, 30, 45, 60};
	private static int minutes;

	private static void sound() {
		title(tr("app.settings"), true);
		if (view != View.SOUND) return;
		Tunes.State s = Tunes.state;
		rows = list(42, bottom(), lines(9) * 26 + 24);
		boolean change = true;
		if (set(0, "tone", tr("tunes.tone." + Tunes.TONES[s.tone]))) s.tone = (s.tone + 1) % Tunes.TONES.length;
		else if (set(1, "fade", s.fade == 0 ? tr("off") : s.fade + " s")) s.fade = step(Tunes.FADES, s.fade);
		else if (set(2, "speed", s.speed / 100.0 + "x")) s.speed = step(Tunes.SPEEDS, s.speed);
		else if (set(3, "even", tr(s.even ? "on" : "off"))) s.even = !s.even;
		else if (set(4, "similar", tr(s.similar ? "on" : "off"))) s.similar = !s.similar;
		else if (set(5, "shuffle", tr(s.shuffle ? "on" : "off"))) Tunes.shuffle();
		else if (set(6, "repeat", tr("tunes.repeat." + s.repeat))) s.repeat = (s.repeat + 1) % 3;
		else if (set(7, "sleep", Tunes.sleep == 0 ? tr("off") : Tunes.sleep < 0 ? tr("tunes.sleep.song") : tr("tunes.sleep.in", (Tunes.sleep - System.currentTimeMillis()) / 60_000 + 1))) {
			// minutes, then the end of the song, then off
			if (Tunes.sleep == 0) minutes = 0;
			if (Tunes.sleep < 0) Tunes.sleep = 0;
			else if (minutes == MINUTES.length) Tunes.sleep = -1;
			else Tunes.sleep = System.currentTimeMillis() + MINUTES[minutes++] * 60_000L;
		} else if (set(8, "volume", Store.settings.media + "%")) volume(0);
		else change = false;
		if (change) Tunes.changed();
		ui.shift(0, 0);
		ui.center(tr("tunes.source"), ui.w / 2, rows + lines(9) * 26 + 8, 1.8, DIM);
		feet();
	}
}
