package dev.resurgence.phone.client;

import static dev.resurgence.phone.client.PhoneUi.*;

import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvents;
import org.lwjgl.glfw.GLFW;

/** The screens of the games. */
final class GamesUi {
	private GamesUi() {}

	private static final int GOLD = 0xFFE0A21B;
	/** Yellow, blue, pink, green, orange, violet, sky, grey: the colours of the tiles. */
	private static final int[] TILES = {0, 0xFFF4B92E, 0xFF3D7DF6, 0xFFEF5078, 0xFF35B65E, 0xFFF4802E, 0xFF9159EE, 0xFF2FB9D8, 0xFF8B8F9C};
	private static final int[] TETRO = {7, 1, 6, 4, 3, 2, 5};

	/** The game or the match now open. */
	static String game = "block";
	static String match = "";
	private static App rankBack = App.GAMES, boardBack = App.GAMES;

	static int color(String g) {
		return switch (g) {
			case "block" -> 0xFF3D7DF6;
			case "chess" -> 0xFF5E8C4A;
			case "jack" -> 0xFFC23B3B;
			case "snake" -> 0xFF2FA866;
			case "tetro" -> 0xFF7C4DE0;
			case "ttt" -> 0xFFE8752E;
			case "four" -> 0xFF2466C9;
			case "merge" -> 0xFF1FA6B8;
			case "flap" -> 0xFF58A9F0;
			case "run" -> 0xFF1E9E5A;
			default -> GOLD;
		};
	}

	static String points(String g, int v) {
		return g.equals("react") ? v + " ms" : String.format("%,d", v);
	}

	static void open(String g) {
		if (!g.equals(game)) playing = false;
		game = g;
		go(Games.isDuel(g) ? App.DUELS : App.GAME);
	}

	static void follow(String ref) {
		if (ref.startsWith("rank:")) {
			game = ref.substring(5);
			rankBack = App.GAMES;
			go(App.RANK);
		} else if (Games.find(ref) != null) {
			show(ref, App.GAMES);
		} else {
			go(App.GAMES);
		}
	}

	private static void show(String id, App from) {
		match = id;
		boardBack = from;
		picked = promoting = looking = -1;
		dragged = leaveAsked = false;
		seenMoves = landed = 0;
		notes.removeIf(n -> id.equals(n.ref()));
		go(App.BOARD);
	}

	static boolean watching(Games.Match m) {
		return PhoneView.open() && app == App.BOARD && match.equals(m.id);
	}

	static void back() {
		switch (app) {
			case BOARD -> go(boardBack);
			case RANK -> go(rankBack);
			case GAME -> {
				if (playing) playing = false;
				else go(App.HOME);
				dirty();
			}
			default -> go(App.HOME);
		}
	}

	/** On a phone that lies the field is at the left, title, numbers and buttons are at the right. */
	private static void field(double y0, double y1) {
		ui.fit(y0, y1, 0, 17);
	}

	/** What stands at this height beside the field. */
	private static void beside(double y, double to) {
		ui.shift(160, to - y);
	}

	// ---- list of games ----

	static void hub() {
		title(tr("app.games"), true);
		if (ui.roundButton("trophy", ui.w - 16, 30, 9, GOLD, WHITE)) {
			ranks(Games.isDuel(game) ? "block" : game, App.GAMES);
			return;
		}
		List<Games.Match> all = Games.state.matches.stream().sorted((a, b) -> order(a) != order(b) ? order(a) - order(b) : Long.compare(b.time, a.time)).toList();
		int cols = ui.lie ? 8 : 4;
		double tiles = (Games.ALL.length + cols - 1) / cols * 43 + 9;
		double y = list(43, 298, tiles + (all.isEmpty() ? 40 : 14 + lines(all.size()) * 31));
		for (int i = 0; i < Games.ALL.length; i++) {
			String g = Games.ALL[i];
			double cx = ui.w / 2 + (i % cols - (cols - 1) / 2.0) * 36.67, cy = y + 19 + i / cols * 43;
			double r = ui.hover(cx - 17, cy - 15, 34, 39) ? 14.5 : 13.5;
			ui.app(cx - r, cy - r, r * 2, r * 2, r * 0.5, color(g));
			ui.icon(g, cx, cy, r * 0.42, WHITE);
			ui.center(Games.name(g), cx, cy + 17.6, Math.min(1.8, 1.8 * 36 / ui.width(Games.name(g), 1.8)), INK);
			if (ui.clicked(cx - 17, cy - 15, 34, 39)) {
				ui.unclip();
				open(g);
				return;
			}
		}
		y += tiles;
		ui.text(tr("matches"), 12, y, 2.4, INK);
		y += 12;
		if (all.isEmpty()) ui.text(tr("no_matches"), 12, y + 4, 2, DIM);
		for (int i = 0; i < all.size(); i++) {
			double at = PhoneUi.cell(i, y, 31);
			if (at > 12 && at < 298 && row(all.get(i), at, App.GAMES)) return;
		}
	}

	private static int order(Games.Match m) {
		return m.stage == Games.Stage.OFFERED ? 0 : Games.myTurn(m) ? 1 : m.stage == Games.Stage.ACTIVE ? 2 : m.stage == Games.Stage.ASKED ? 3 : 4;
	}

	private static String line(Games.Match m) {
		return switch (m.stage) {
			case OFFERED -> tr("m.offered");
			case ASKED -> tr("m.asked");
			case ACTIVE -> m.draw == 2 ? tr("m.draw") : tr(Games.myTurn(m) ? "m.mine" : m.planned.isEmpty() ? "m.theirs" : "m.planned");
			case OVER -> switch (m.end) {
				case "declined", "cancelled", "gone", "aborted" -> tr("m." + m.end);
				default -> tr(Games.outcome(m) > 0 ? "m.won" : Games.outcome(m) < 0 ? "m.lost" : "m.drawn");
			};
		};
	}

	private static boolean row(Games.Match m, double y, App from) {
		ui.round(7, y, 146, 28, 8, ui.hover(7, y, 146, 28) ? FIELD : PANEL);
		ui.app(12, y + 5, 18, 18, 5.5, color(m.game));
		ui.icon(m.game, 21, y + 14, 3.8, WHITE);
		ui.text(ui.trim(Games.friendly(m) ? Games.opponent(m) : tr("the_phone") + " - " + Games.opponent(m), 82, 2.4), 36, y + 6.4, 2.4, INK);
		boolean now = order(m) < 2;
		ui.text(ui.trim(line(m), 106, 2), 36, y + 17.4, 2, now ? accent() : DIM);
		ui.right(when(m.time), 147, y + 7, 1.9, DIM);
		if (now) ui.disc(144, y + 19, 2, accent());
		if (!ui.clicked(7, y, 146, 28)) return false;
		ui.unclip();
		show(m.id, from);
		return true;
	}

	// ---- choice of the opponent ----

	static void duels() {
		title(Games.name(game), true);
		boolean chess = game.equals("chess");
		List<Games.Match> open = Games.state.matches.stream().filter(m -> m.game.equals(game) && m.stage != Games.Stage.OVER).sorted((a, b) -> order(a) - order(b)).toList();
		List<UUID> friends = friends();
		// two columns on a phone that lies: the matches with the computer and the open ones, then the friends
		double here = 60 + (open.isEmpty() ? 0 : 14 + open.size() * 31) + (chess ? 46 : 0), there = 16 + (chess ? 24 : 0) + Math.max(1, friends.size()) * 30;
		double y0 = list(43, 298, ui.lie ? Math.max(here, there) : here + there), y = y0;
		ui.round(7, y + 2, 146, 48, 10, PANEL);
		ui.icon("phone", 19, y + 14, 3.6, accent());
		ui.text(tr("vs_phone"), 29, y + 11.4, 2.4, INK);
		int[] r = Games.record("", game);
		ui.right(r[0] + "-" + r[1] + "-" + r[2], 147, y + 11.8, 2, DIM);
		for (int i = 0; i < 3; i++) {
			if (button(tr("level." + i), 32 + i * 48, y + 36, 44, new int[] {GREEN, accent(), RED}[i])) {
				ui.unclip();
				show(Games.againstPhone(game, i).id, App.DUELS);
				return;
			}
		}
		y += 60;
		if (chess) {
			double line = y;
			for (String s : ui.wrap(tr("how.chess"), 140, 2)) {
				ui.text(s, 12, line, 2, DIM);
				line += 9;
			}
			y += 46;
		}
		if (!open.isEmpty()) {
			ui.text(tr("matches"), 12, y, 2.4, INK);
			y += 12;
			for (Games.Match m : open) {
				if (y > 12 && y < 298 && row(m, y, App.DUELS)) return;
				y += 31;
			}
			y += 2;
		}
		if (ui.lie) {
			ui.shift(160, 0);
			y = y0 + 4;
		}
		ui.text(tr("challenge_friend"), 12, y, 2.4, INK);
		y += 12;
		if (game.equals("chess")) {
			double w = 146.0 / SPEEDS.length;
			for (int i = 0; i < SPEEDS.length; i++) {
				double x = 7 + i * w;
				boolean on = i == speed;
				ui.round(x + 0.8, y, w - 1.6, 16, 5, on ? accent() : ui.hover(x, y, w, 16) ? FIELD : PANEL);
				String s = SPEEDS[i][0] == 0 ? "∞" : Games.speed(SPEEDS[i][0], SPEEDS[i][1]).replace(" min", "'");
				ui.center(s, x + w / 2, y + 5.2, 2.2, on ? WHITE : INK);
				if (ui.clicked(x, y, w, 16)) speed = i;
			}
			y += 24;
		}
		if (friends.isEmpty()) ui.text(tr("nobody"), 12, y + 4, 2, DIM);
		for (UUID id : friends) {
			if (y > 13 && y < 298) {
				Store.Contact c = Store.contact(id);
				boolean online = Link.online(id);
				friendFace(id, 10, y + 5, 17);
				ui.text(ui.trim(c.name, 60, 2.4), 33, y + 6, 2.4, INK);
				int[] w = Games.record(id.toString(), game);
				ui.disc(34.6, y + 18.6, 1.7, online ? GREEN : DIM);
				ui.text(w[0] + "-" + w[1] + "-" + w[2], 39, y + 16.4, 2, DIM);
				if (button(tr("challenge"), 128, y + 14, 46, accent())) {
					boolean clock = game.equals("chess") && SPEEDS[speed][0] > 0;
					Games.Match m = Games.challenge(id, game, null, clock ? SPEEDS[speed][0] : 0, clock ? SPEEDS[speed][1] : 0);
					if (m == null) {
						toast(tr("too_many"));
					} else {
						ui.unclip();
						show(m.id, App.DUELS);
						toast(tr(clock && m.minutes == 0 ? "challenge_old" : online ? "challenge_sent" : "challenge_later"));
						return;
					}
				}
			}
			y += 30;
		}
	}

	/** Minutes for each player and seconds for each move; the first has no clock. */
	private static final int[][] SPEEDS = {{0, 0}, {1, 0}, {3, 0}, {3, 2}, {5, 0}, {10, 0}, {15, 10}};
	private static int speed = 5;

	private static List<UUID> friends() {
		return Store.book.contacts.keySet().stream().map(UUID::fromString)
				.sorted((a, b) -> Link.online(a) != Link.online(b) ? Link.online(a) ? -1 : 1 : Store.contact(a).name.compareToIgnoreCase(Store.contact(b).name)).toList();
	}

	// ---- a match ----

	private static int picked = -1, promoting = -1;
	private static boolean leaveAsked;
	/** Chess: the piece follows the mouse; it was already chosen before this press. */
	private static boolean dragged, wasPicked;
	/** Chess: how many moves of the match are shown, -1 for all. */
	private static int looking = -1;

	/** The right button: forgets the planned moves and the chosen piece. False when there is nothing to forget. */
	static boolean cancel() {
		Games.Match m = app == App.BOARD ? Games.find(match) : null;
		if (m == null || m.planned.isEmpty() && picked < 0 && promoting < 0 && looking < 0) return false;
		m.planned.clear();
		picked = promoting = looking = -1;
		dragged = false;
		dirty();
		return true;
	}

	/** Arrows go through the moves already played. */
	static boolean boardKey(int key) {
		Games.Match m = Games.find(match);
		if (m == null || !m.game.equals("chess")) return false;
		switch (key) {
			case GLFW.GLFW_KEY_LEFT -> look(m, -1);
			case GLFW.GLFW_KEY_RIGHT -> look(m, 1);
			case GLFW.GLFW_KEY_UP -> look(m, -9999);
			case GLFW.GLFW_KEY_DOWN -> look(m, 9999);
			default -> {
				return false;
			}
		}
		return true;
	}

	private static void look(Games.Match m, int by) {
		int all = m.moves.size(), at = Math.clamp((looking < 0 ? all : looking) + by, 0, all);
		looking = at == all ? -1 : at;
		picked = promoting = -1;
		dragged = false;
	}

	static void board() {
		Games.Match m = Games.find(match);
		if (m == null) {
			go(App.GAMES);
			return;
		}
		ui.shift(160, 0);
		title(Games.name(m.game), true);
		if (m.minutes > 0) ui.right(Games.speed(m.minutes, m.add), 130, 27.4, 2.2, DIM);
		if (m.stage == Games.Stage.ACTIVE && ui.roundButton("flag", 144, 30, 9, leaveAsked ? RED : FIELD, leaveAsked ? WHITE : INK)) {
			if (leaveAsked) {
				Games.leave(m);
				leaveAsked = false;
				return;
			}
			leaveAsked = true;
			toast(tr(Games.canAbort(m) ? "press_to_abort" : "press_to_leave"));
		}
		Games.think(m);
		boolean turn = Games.myTurn(m), chess = m.game.equals("chess");
		player(m, false, 45, m.stage == Games.Stage.ACTIVE && !turn);
		field(chess ? 65 : 66, chess ? 217 : 214);
		switch (m.game) {
			case "chess" -> chess(m, turn);
			case "four" -> four(m, turn);
			default -> ttt(m, turn);
		}
		beside(chess ? 220 : 224, 68);
		player(m, true, chess ? 220 : 224, turn);
		beside(242, chess ? 95 : 100);
		int state = Games.outcome(m);
		if (promoting < 0) {
			ui.center(line(m), 80, chess ? 242 : 249, 2.8, m.stage == Games.Stage.OVER ? state > 0 ? GREEN : state < 0 ? RED : INK : turn ? accent() : DIM);
			if (chess) moves(m);
			String why = m.stage == Games.Stage.OVER ? Games.reason(m) : "";
			if (!why.isEmpty()) ui.center(tr("end." + why), 80, chess ? 252 : 259, 2, DIM);
		}
		switch (m.stage) {
			case OFFERED -> {
				if (button(tr("refuse"), 44, 280, 62, FIELD)) {
					Games.leave(m);
					go(boardBack);
				} else if (button(tr("play"), 116, 280, 62, GREEN)) {
					Games.accept(m);
				}
			}
			case ASKED -> {
				if (button(tr("withdraw"), 80, 280, 90, FIELD)) {
					Games.leave(m);
					go(boardBack);
				}
			}
			case OVER -> {
				if (button(tr("rematch"), 80, 280, 84, accent())) {
					Games.Match next = Games.friendly(m) ? Games.challenge(Games.friend(m), m.game, !m.first, m.minutes, m.add) : Games.againstPhone(m.game, m.level);
					if (next != null) show(next.id, boardBack);
				}
			}
			case ACTIVE -> {
				if (chess && m.rules > 0 && promoting < 0 && button(tr(m.draw == 2 ? "draw.accept" : m.draw == 1 ? "draw.waiting" : "draw.offer"), 80, 280, 84, m.draw == 2 ? GREEN : FIELD)) Games.draw(m);
			}
		}
		if (chess && !m.moves.isEmpty() && m.stage != Games.Stage.OFFERED && promoting < 0) {
			if (ui.roundButton("back", 20, 280, 10, FIELD, INK)) look(m, -1);
			if (ui.roundButton("right", 140, 280, 10, looking < 0 ? PANEL : FIELD, looking < 0 ? DIM : INK)) look(m, 1);
		}
	}

	private static String writtenFor = "";
	private static List<String> written = List.of();

	/** The last moves in the usual notation, the one on the board in evidence. */
	private static void moves(Games.Match m) {
		String key = m.id + m.moves.size() + PhoneUi.tr("chess.letters");
		if (!key.equals(writtenFor)) {
			writtenFor = key;
			written = Chess.notation(m.moves, tr("chess.letters"));
		}
		int at = looking < 0 ? written.size() : looking, first = Math.max(0, (Math.max(at, 1) - 1) / 2 * 2 - 4), last = Math.min(written.size(), first + 6);
		double size = 2, x = 0;
		for (int pass = 0; pass < 2; pass++) {
			double w = 0;
			for (int i = first; i < last; i++) {
				if (i % 2 == 0) {
					String n = i / 2 + 1 + ".";
					if (pass == 1) ui.text(n, x + w, 262, size, DIM);
					w += ui.width(n, size) + 1.5;
				}
				double wide = ui.width(written.get(i), size);
				if (pass == 1) {
					if (i == at - 1) ui.round(x + w - 1.2, 260.4, wide + 2.4, 9, 2, FIELD);
					ui.text(written.get(i), x + w, 262, size, i == at - 1 ? INK : DIM);
				}
				w += wide + 4;
			}
			x = 80 - (w - 4) / 2;
		}
	}

	private static String time(long ms) {
		// whole seconds are rounded up, as on the clocks of the tournaments; the last ten show the tenths
		if (ms < 10_000) return String.format(java.util.Locale.ROOT, "0:%04.1f", Math.floor(ms / 100.0) / 10);
		long s = (ms + 999) / 1000;
		return s >= 3600 ? String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format("%d:%02d", s / 60, s % 60);
	}

	private static void player(Games.Match m, boolean me, double y, boolean moves) {
		Minecraft mc = Minecraft.getInstance();
		if (moves) ui.round(4, y - 1.5, 152, 19, 6, accent() & 0xFFFFFF | 0x38000000);
		if (me) face(mc.getUser().getProfileId(), 8, y + 1, 14);
		else if (Games.friendly(m)) friendFace(Games.friend(m), 8, y + 1, 14);
		else ui.icon("phone", 15, y + 8, 5, INK);
		boolean first = me == m.first, chess = m.game.equals("chess");
		String name = me ? mc.getUser().getName() : Games.friendly(m) ? Games.opponent(m) : tr("the_phone") + (chess ? " - " + Games.opponent(m) : "");
		ui.text(ui.trim(name, 82, 2.4), 27, chess ? y + 1.8 : y + 5.4, 2.4, INK);
		if (chess) {
			taken(m, first, 27, y + 12.2);
			if (m.minutes > 0) {
				long left = m.stage == Games.Stage.OFFERED || m.stage == Games.Stage.ASKED ? m.minutes * 60_000L : Games.left(m, me);
				boolean runs = m.since > 0 && moves || m.stage == Games.Stage.ACTIVE && moves, short_ = left < 20_000 && m.stage == Games.Stage.ACTIVE;
				ui.round(117, y + 1, 36, 14, 4, short_ ? RED : runs ? 0xFFF4F5F7 : FIELD);
				ui.center(time(left), 135, y + 4.6, 3, short_ ? WHITE : runs ? 0xFF1D1F25 : DIM);
			}
		}
		if (!me && Games.friendly(m)) {
			boolean on = Link.online(Games.friend(m));
			if (chess && m.minutes > 0) ui.disc(23.4, y + 14, 2, on ? GREEN : DIM);
			else ui.right(tr(on ? "online" : "offline"), 152, y + 5.8, 2, on ? GREEN : DIM);
		} else if (!me && !chess) {
			ui.right(Games.opponent(m), 152, y + 5.8, 2, DIM);
		}
		if (m.game.equals("four") && me) ui.disc(147, y + 8, 5, first ? TILES[3] : TILES[1]);
		else if (m.game.equals("ttt") && me) mark(first, 147, y + 8, 4.4, 1.8);
	}

	/** The pieces this player has taken, and by how much they are ahead. */
	private static void taken(Games.Match m, boolean white, double x, double y) {
		int[] board = shown(m).board, start = {0, 8, 2, 2, 2, 1}, worth = {0, 1, 3, 3, 5, 9};
		int ahead = 0;
		int[] have = new int[6];
		for (int p : board) {
			int kind = Math.abs(p);
			if (kind == 0 || kind == Chess.KING) continue;
			ahead += (p > 0) == white ? worth[kind] : -worth[kind];
			if ((p > 0) != white) have[kind]++;
		}
		// pawns that have become something else were not taken
		int more = 0;
		for (int k = 2; k < 6; k++) more += Math.max(0, have[k] - start[k]);
		for (int k = 1; k < 6; k++) {
			int n = start[k] - have[k] - (k == 1 ? more : 0);
			for (int i = 0; i < n; i++, x += 3) ui.piece(k, x + 2, y, 6.4, white ? 0xFF33353C : 0xFFFCFCFA, white ? 0xFF8C8F99 : 0xFF4A4D55);
			if (n > 0) x += 2.4;
		}
		if (ahead > 0) ui.text("+" + ahead, x + 2, y - 2.6, 1.8, DIM);
	}

	private static String shownFor = "";
	private static Chess shown;

	/** The match as it stood at the move now on the board. */
	private static Chess shown(Games.Match m) {
		if (looking < 0 || looking >= m.moves.size()) return (Chess) Games.board(m);
		String key = m.id + "/" + looking;
		if (!key.equals(shownFor)) {
			shownFor = key;
			shown = (Chess) Duel.replay(m.game, m.rules, List.copyOf(m.moves.subList(0, looking)));
		}
		return shown;
	}

	private static float since(Games.Match m, int length) {
		return Math.min(1, (System.currentTimeMillis() - m.moved) / (float) length);
	}

	private static int seenMoves, landed;

	private static void chess(Games.Match m, boolean turn) {
		if (seenMoves != m.moves.size()) {
			// something new has happened: back to the present
			if (looking >= 0 && m.moves.size() > seenMoves) looking = -1;
			seenMoves = m.moves.size();
			if (promoting >= 0 && !turn) promoting = -1;
		}
		Chess c = shown(m);
		int ply = looking; // a click below can change it, this picture still shows the same move
		double x0 = 4, y0 = 65, size = 19;
		boolean white = m.first, live = looking < 0, active = live && m.stage == Games.Stage.ACTIVE;
		// before the friend has played, moves are only planned, one after the other
		boolean plan = active && (!turn || !m.planned.isEmpty());
		int[] board = plan ? c.planned(m.planned) : c.board;
		int over = -1;
		if (ui.hover(x0, y0, size * 8, size * 8)) {
			int col = (int) ((ui.mouseX - x0) / size), row = 7 - (int) ((ui.mouseY - y0) / size);
			over = Math.clamp(white ? col + row * 8 : 63 - col - row * 8, 0, 63);
		}
		if (!active) {
			picked = promoting = -1;
			dragged = false;
			if (!live && over >= 0 && ui.click) {
				ui.click = false;
				looking = -1;
			}
		}
		if (picked >= 0 && board[picked] * (white ? 1 : -1) <= 0) picked = -1; // taken in the meantime
		if (active && promoting < 0 && (ui.click || ui.release)) {
			boolean press = ui.click;
			int move = picked >= 0 && over >= 0 && over != picked ? wish(c, board, plan, picked, over) : -1;
			if (move >= 0 && (press || dragged)) {
				ui.click = false;
				if (!press) landed = m.moves.size() + 1; // already in its place
				if (move >> 12 > 0) promoting = move & 0xFFF;
				else make(m, plan, move);
				picked = -1;
				dragged = false;
			} else if (press && over >= 0) {
				ui.click = false;
				boolean mine = board[over] * (white ? 1 : -1) > 0;
				wasPicked = mine && picked == over;
				picked = mine ? over : -1;
				dragged = mine;
				if (!mine && plan && !m.planned.isEmpty()) m.planned.clear(); // a click elsewhere takes the plans back
			} else if (!press) {
				if (dragged && wasPicked && over == picked) picked = -1;
				dragged = false;
			}
		}
		if (!ui.down) dragged = false;
		if (live) c = (Chess) Games.board(m);
		plan = active && m.stage == Games.Stage.ACTIVE && (!Games.myTurn(m) || !m.planned.isEmpty());
		board = plan ? c.planned(m.planned) : c.board;
		int shownMoves = live ? m.moves.size() : ply;
		int last = shownMoves == 0 ? -1 : m.moves.get(shownMoves - 1);
		int check = c.checked() ? c.king(c.turn() == 0) : -1;
		float t = live && landed != m.moves.size() ? since(m, 150) : 1;
		List<Integer> targets = picked < 0 ? List.of() : plan ? c.reach(board, picked) : c.from(picked).stream().map(v -> v >> 6 & 63).toList();
		for (int pass = 0; pass < 2; pass++) {
			for (int i = 0; i < 64; i++) {
				int sq = i;
				double[] at = square(sq, white, x0, y0, size);
				boolean light = ((sq ^ sq >> 3) & 1) == 1;
				if (pass == 0) {
					boolean planned = m.planned.stream().anyMatch(v -> (v & 63) == sq || (v >> 6 & 63) == sq);
					int color = sq == check ? 0xFFE05A4E : planned && plan ? light ? 0xFFEB7D6A : 0xFFD46C51 : sq == picked || last >= 0 && (sq == (last & 63) || sq == (last >> 6 & 63)) ? light ? 0xFFF5F682 : 0xFFB9CA43 : light ? 0xFFEBECD0 : 0xFF739552;
					ui.rect(at[0], at[1], size, size, color);
					int col = (int) Math.round((at[0] - x0) / size), row = (int) Math.round((at[1] - y0) / size), ink = light ? 0xFF739552 : 0xFFEBECD0;
					if (col == 0) ui.text("" + ((sq >> 3) + 1), at[0] + 1, at[1] + 1.2, 1.5, ink);
					if (row == 7) ui.right("" + (char) ('a' + (sq & 7)), at[0] + size - 1, at[1] + size - 5, 1.5, ink);
					if (over == sq && dragged && picked != sq) ui.outline(at[0] + 0.7, at[1] + 0.7, size - 1.4, size - 1.4, 0, 0xE0FFFFFF);
				} else {
					int p = board[sq];
					if (p != 0 && !(dragged && sq == picked)) {
						double x = at[0], y = at[1];
						if (t < 1 && last >= 0 && sq == (last >> 6 & 63) && !plan || t < 1 && last >= 0 && plan && m.planned.isEmpty() && sq == (last >> 6 & 63)) {
							double[] from = square(last & 63, white, x0, y0, size);
							x = from[0] + (x - from[0]) * t;
							y = from[1] + (y - from[1]) * t;
						}
						piece(p, x + size / 2, y + size / 2, size);
					}
					if (targets.contains(sq)) {
						if (p != 0) ui.ring(at[0] + size / 2, at[1] + size / 2, size / 2 - 1, 1.8, 0x48000000);
						else ui.disc(at[0] + size / 2, at[1] + size / 2, 3.1, 0x38000000);
					}
				}
			}
		}
		if (dragged && picked >= 0) piece(board[picked], ui.mouseX, ui.mouseY, size * 1.25);
		if (promoting >= 0) {
			beside(242, 95);
			ui.round(22, 242, 116, 30, 8, PANEL);
			for (int i = 0; i < 4; i++) {
				int kind = new int[] {Chess.QUEEN, Chess.KNIGHT, Chess.ROOK, Chess.BISHOP}[i];
				double cx = 38 + i * 28;
				if (ui.hover(cx - 13, 244, 26, 26)) ui.round(cx - 13, 244, 26, 26, 6, FIELD);
				piece(white ? kind : -kind, cx, 257, 25);
				if (ui.clicked(cx - 13, 244, 26, 26)) {
					make(m, plan, promoting | kind << 12);
					promoting = -1;
					return;
				}
			}
			if (ui.click) promoting = -1; // anywhere else: thought better of it
		}
	}

	private static void piece(int p, double cx, double cy, double size) {
		ui.piece(Math.abs(p), cx, cy, size * 0.88, p > 0 ? 0xFFFCFCFA : 0xFF33353C, p > 0 ? 0xFF4A4D55 : 0xFF111216);
	}

	private static void make(Games.Match m, boolean plan, int move) {
		if (!plan) {
			Games.play(m, move);
		} else if (m.planned.size() < 20) {
			m.planned.add(move);
			CallClient.play(SoundEvents.WOOD_PLACE, 1.9F);
		}
	}

	/** The move from one square to the other, or -1; with a promotion still to choose it says queen. */
	private static int wish(Chess c, int[] board, boolean plan, int from, int to) {
		if (!plan) {
			int castle = c.castleWith(from, to);
			return castle >= 0 ? castle : c.from(from).stream().filter(v -> (v >> 6 & 63) == to).findFirst().orElse(-1);
		}
		int p = board[from], s = Integer.signum(p);
		if (Math.abs(p) == Chess.KING && board[to] == s * Chess.ROOK && from >> 3 == to >> 3) {
			int castle = from + (to > from ? 2 : -2);
			if (Math.abs(to - from) > 2 && c.reach(board, from).contains(castle)) return from | castle << 6;
		}
		if (!c.reach(board, from).contains(to)) return -1;
		return from | to << 6 | (Math.abs(p) == Chess.PAWN && (to < 8 || to > 55) ? Chess.QUEEN << 12 : 0);
	}

	private static double[] square(int sq, boolean white, double x0, double y0, double size) {
		int col = white ? sq & 7 : 7 - (sq & 7), row = white ? 7 - (sq >> 3) : sq >> 3;
		return new double[] {x0 + col * size, y0 + row * size};
	}

	private static void four(Games.Match m, boolean turn) {
		Duel.Four f = (Duel.Four) Games.board(m);
		double size = 21, x0 = 6.5, y0 = 82;
		int col = ui.hover(x0, y0 - 14, size * 7, size * 6 + 14) ? Math.clamp((int) ((ui.mouseX - x0) / size), 0, 6) : -1;
		int mine = m.first ? TILES[3] : TILES[1];
		if (turn && col >= 0 && f.legal(col)) {
			ui.disc(x0 + size * (col + 0.5), y0 - 9, 6, mine);
			if (ui.clicked(x0, y0 - 14, size * 7, size * 6 + 14)) Games.play(m, col);
		}
		ui.round(x0 - 2, y0 - 2, size * 7 + 4, size * 6 + 4, 8, 0xFF2466C9);
		int last = m.moves.isEmpty() ? -1 : m.moves.getLast(), top = last < 0 ? -1 : f.height(last) - 1;
		int[] line = m.stage == Games.Stage.OVER && last >= 0 ? f.line(last, top) : null;
		float t = since(m, 260);
		for (int i = 0; i < 42; i++) {
			double cx = x0 + size * (i % 7 + 0.5), cy = y0 + size * (5 - i / 7 + 0.5);
			ui.disc(cx, cy, 8.6, 0xFF173F80);
			if (f.cells[i] == 0) continue;
			boolean falling = t < 1 && last == i % 7 && top == i / 7;
			if (falling) cy = y0 + size / 2 + (cy - y0 - size / 2) * t * t;
			ui.disc(cx, cy, 8.6, f.cells[i] == 1 ? TILES[3] : TILES[1]);
			ui.ring(cx, cy, 5.6, 1, 0x40FFFFFF);
			if (line != null) for (int c : line) if (c == i) ui.ring(cx, cy, 8, 1.8, WHITE);
		}
	}

	private static void mark(boolean cross, double cx, double cy, double r, double thick) {
		if (cross) {
			ui.line(cx - r, cy - r, cx + r, cy + r, thick, TILES[3]);
			ui.line(cx + r, cy - r, cx - r, cy + r, thick, TILES[3]);
		} else {
			ui.ring(cx, cy, r, thick, TILES[2]);
		}
	}

	private static void ttt(Games.Match m, boolean turn) {
		Duel.Tris t = (Duel.Tris) Games.board(m);
		double size = 46, x0 = 11, y0 = 74;
		for (int i = 0; i < 9; i++) {
			double x = x0 + i % 3 * size, y = y0 + i / 3 * size;
			boolean free = turn && t.cells[i] == 0;
			ui.round(x + 1.5, y + 1.5, size - 3, size - 3, 7, free && ui.hover(x, y, size, size) ? FIELD : PANEL);
			if (free && ui.clicked(x, y, size, size)) {
				Games.play(m, i);
				turn = false;
			}
			if (t.cells[i] != 0) mark(t.cells[i] == 1, x + size / 2, y + size / 2, 11, 4);
		}
		int[] line = t.line();
		if (line != null) {
			double ax = x0 + (line[0] % 3 + 0.5) * size, ay = y0 + (line[0] / 3 + 0.5) * size, bx = x0 + (line[2] % 3 + 0.5) * size, by = y0 + (line[2] / 3 + 0.5) * size;
			ui.line(ax, ay, bx, by, 3, INK);
		}
	}

	// ---- rankings ----

	private static void ranks(String g, App from) {
		game = g;
		rankBack = from;
		go(App.RANK);
	}

	static void rank() {
		title(tr("ranking"), true);
		boolean lie = ui.lie;
		for (int i = 0; i < Games.SOLO.length; i++) {
			String g = Games.SOLO[i];
			double cx = lie ? 80 + (i % 4 - 1.5) * 30 : 80 + (i - (Games.SOLO.length - 1) / 2.0) * 19, cy = lie ? 60 + i / 4 * 27 : 57;
			boolean on = g.equals(game);
			ui.app(cx - 8.5, cy - 8.5, 17, 17, 5.4, on ? color(g) : FIELD);
			ui.icon(g, cx, cy, 3.6, on ? WHITE : DIM);
			if (ui.clicked(cx - 9.5, cy - 12, 19, 26)) {
				game = g;
				scroll = 0;
			}
		}
		ui.center(Games.name(game), 80, lie ? 108 : 77, 2.8, INK);
		ui.center(tr("rank_note"), 80, lie ? 126 : 290, 1.9, DIM);
		List<Games.Place> all = Games.ranking(game);
		ui.shift(160, 0);
		double top = lie ? 26 : 92, y = list(top, lie ? 298 : 284, all.size() * 27);
		places(all, y, top, 284, all.size());
		if (all.isEmpty()) ui.center(tr("no_scores"), 80, lie ? 85 : 150, 2, DIM);
	}

	private static void places(List<Games.Place> all, double y, double top, double bottom, int max) {
		for (int i = 0; i < Math.min(max, all.size()); i++, y += 27) {
			if (y < top - 27 || y > bottom) continue;
			Games.Place p = all.get(i);
			ui.round(7, y, 146, 24, 7, p.id() == null ? accent() & 0xFFFFFF | 0x40000000 : PANEL);
			int medal = i == 0 ? GOLD : i == 1 ? 0xFF9DA3B0 : i == 2 ? 0xFFB9743A : 0;
			if (medal != 0) ui.disc(18, y + 12, 6.4, medal);
			ui.center("" + (i + 1), 18, y + 9.4, 2.3, medal != 0 ? WHITE : DIM);
			if (p.id() == null) face(Minecraft.getInstance().getUser().getProfileId(), 29, y + 5, 14);
			else friendFace(p.id(), 29, y + 5, 14);
			ui.text(ui.trim(p.name(), 58, 2.3), 48, y + 9.4, 2.3, INK);
			ui.right(points(game, p.score()), 147, y + 9.4, 2.3, INK);
		}
	}

	// ---- games for points ----

	private static final Random RANDOM = new Random();
	static boolean playing, paused, record;
	private static long lastStep, clearedAt;
	static Solo.Blocks blocks;
	static Solo.Snake snake;
	static Solo.Tetro tetro;
	static Solo.Jack jack;
	private static int bet = 50;
	static Solo.Merge merge;
	private static Solo.Flap flap;
	private static long mergedAt, flapAt;
	private static double swipeX = -1, swipeY;

	static boolean dragging() {
		return app == App.BOARD ? dragged : app == App.GAME && playing && game.equals("block") && picked >= 0;
	}

	/** Games in which the whole picture runs. */
	static boolean fast() {
		return app == App.GAME && playing && !paused && !over() && (game.equals("run") || game.equals("flap"));
	}

	/** True while something moves by itself. */
	static boolean animated() {
		if (app == App.BOARD) {
			Games.Match m = Games.find(match);
			return m != null && System.currentTimeMillis() - m.moved < 400;
		}
		if (app == App.GAME && playing && (game.equals("merge") && System.currentTimeMillis() - mergedAt < 260 || (game.equals("flap") || game.equals("run")) && !paused && !over())) return true;
		return app == App.GAME && playing && game.equals("block") && System.currentTimeMillis() - clearedAt < 500;
	}

	private static boolean over() {
		return switch (game) {
			case "block" -> blocks != null && blocks.over;
			case "snake" -> snake != null && snake.over;
			case "tetro" -> tetro != null && tetro.over;
			case "merge" -> merge != null && merge.over;
			case "flap" -> flap != null && flap.over;
			case "run" -> run != null && run.over;
			default -> false;
		};
	}

	private static boolean started() {
		return switch (game) {
			case "block" -> blocks != null && !blocks.over;
			case "snake" -> snake != null && !snake.over;
			case "tetro" -> tetro != null && !tetro.over;
			case "merge" -> merge != null && !merge.over;
			case "flap" -> flap != null && !flap.over;
			case "run" -> run != null && !run.over;
			default -> false;
		};
	}

	private static void begin() {
		playing = true;
		paused = record = false;
		picked = -1;
		lastStep = System.currentTimeMillis();
		switch (game) {
			case "block" -> blocks = new Solo.Blocks(RANDOM);
			case "snake" -> snake = new Solo.Snake(RANDOM);
			case "tetro" -> tetro = new Solo.Tetro(RANDOM);
			case "merge" -> {
				merge = new Solo.Merge(RANDOM);
				swipeX = -1;
			}
			case "flap" -> {
				flap = new Solo.Flap(RANDOM);
				flapAt = 0;
			}
			case "run" -> {
				run = new Solo.Run(RANDOM);
				runAt = 0;
				swipeX = -1;
			}
			case "jack" -> {
				if (jack == null) jack = new Solo.Jack(Games.state.chips, RANDOM);
			}
			default -> {
				times = new int[5];
				round = 0;
				light = 0;
			}
		}
	}

	/** Moves the games that do not wait for the player. */
	static void tick() {
		boolean here = PhoneView.open() && app == App.GAME && playing;
		if (!here) {
			// whoever leaves finds the game stopped, not lost
			if (playing) paused = true;
			if (app != App.GAME) playing = false;
			if (light == 1) light = 0;
			return;
		}
		if (paused || over()) return;
		long now = System.currentTimeMillis();
		if (game.equals("snake") && now - lastStep >= snake.pace()) {
			lastStep = now;
			int before = snake.score;
			snake.step();
			if (snake.score > before) CallClient.play(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.5F);
			if (snake.over) finish(snake.score);
			dirty();
		} else if (game.equals("tetro")) {
			double ms = Math.min(250, now - lastStep);
			lastStep = now;
			int y = tetro.y;
			if (tetro.pass(ms)) settled();
			else if (tetro.y != y) dirty();
		} else if (game.equals("flap")) {
			fly();
		} else if (game.equals("run")) {
			race();
		} else if (game.equals("react") && light == 1 && System.nanoTime() >= greenAt) {
			light = 2;
			shownAt = 0;
			dirty = true;
			lastDraw = 0;
		}
	}

	private static void fly() {
		long now = System.nanoTime();
		double dt = flapAt == 0 ? 0 : Math.min(0.1, (now - flapAt) / 1.0e9);
		flapAt = now;
		int before = flap.score;
		// small equal steps, so a slow computer plays the same game
		for (int n = (int) Math.ceil(dt / 0.008); n > 0; n--) flap.step(dt / Math.ceil(dt / 0.008));
		if (flap.score > before) {
			CallClient.play(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.4F);
			if (flap.score == PIG) {
				CallClient.play(SoundEvents.PIG_AMBIENT, 1);
				Fx.found("pig");
			}
		}
		if (flap.over) {
			CallClient.play(flap.score >= PIG ? SoundEvents.PIG_HURT : SoundEvents.CHICKEN_HURT, 1);
			finish(flap.score);
		}
	}

	private static void flap() {
		flap.flap();
		CallClient.play(SoundEvents.CHICKEN_AMBIENT, 1.5F);
	}

	private static void merge(int dx, int dy) {
		int before = merge.richest();
		if (!merge.move(dx, dy)) return;
		mergedAt = System.currentTimeMillis();
		if (!merge.merged.isEmpty()) CallClient.play(SoundEvents.AMETHYST_BLOCK_HIT, 0.8F + merge.merged.size() * 0.15F);
		if (merge.richest() > before && merge.richest() > 7) CallClient.play(SoundEvents.PLAYER_LEVELUP, 1.6F);
		if (merge.richest() > before && merge.richest() == 11) toast(tr("merge.won"));
		if (merge.over) finish(merge.score);
	}

	private static long featAt;

	private static void settled() {
		if (!tetro.feat.isEmpty()) {
			featAt = System.currentTimeMillis();
			boolean big = tetro.feat.startsWith("spin") || tetro.feat.equals("four") || tetro.feat.equals("clear");
			CallClient.play(big ? SoundEvents.PLAYER_LEVELUP : SoundEvents.AMETHYST_BLOCK_HIT, big ? 1.7F : 1.2F + Math.max(0, tetro.combo) * 0.08F);
		}
		if (tetro.over) finish(tetro.score);
		dirty();
	}

	private static void finish(int score) {
		record = Games.score(game, score);
		CallClient.play(record ? SoundEvents.PLAYER_LEVELUP : SoundEvents.AMETHYST_BLOCK_HIT, record ? 1.3F : 0.6F);
		picked = -1;
	}

	static boolean key(int key, boolean again) {
		if (!playing || over()) return false;
		int dx = key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_A ? -1 : key == GLFW.GLFW_KEY_RIGHT || key == GLFW.GLFW_KEY_D ? 1 : 0;
		int dy = key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_W ? -1 : key == GLFW.GLFW_KEY_DOWN || key == GLFW.GLFW_KEY_S ? 1 : 0;
		boolean space = key == GLFW.GLFW_KEY_SPACE, moves = moving();
		if (moves && key == GLFW.GLFW_KEY_P && !again) {
			paused = !paused;
			return true;
		}
		if (moves && paused && (space || dx != 0 || dy != 0)) {
			resume();
			return true;
		}
		switch (game) {
			case "snake" -> {
				if (dx == 0 && dy == 0) return space;
				snake.turn(dx, dy);
				return true;
			}
			case "tetro" -> {
				if (dx != 0) tetro.move(dx);
				else if (dy > 0) soft();
				else if (dy < 0 && !again) tetro.rotate(1);
				else if ((key == GLFW.GLFW_KEY_Q || key == GLFW.GLFW_KEY_Z) && !again) tetro.rotate(-1);
				else if (space && !again) drop();
				else if (key == GLFW.GLFW_KEY_C && !again) hold();
				else return dy != 0 || space || key == GLFW.GLFW_KEY_C || key == GLFW.GLFW_KEY_Q || key == GLFW.GLFW_KEY_Z;
				return true;
			}
			case "merge" -> {
				if (dx == 0 && dy == 0) return space;
				if (!again) merge(dx, dx != 0 ? 0 : dy);
				return true;
			}
			case "flap" -> {
				if (!space && dy >= 0) return dx != 0 || dy != 0;
				if (!again) flap();
				return true;
			}
			case "run" -> {
				if (space) dy = -1;
				if (dx == 0 && dy == 0) return false;
				if (!again) steer(dx, dy);
				return true;
			}
			case "react" -> {
				if (space && !again) {
					pressedAt = System.nanoTime();
					react();
				}
				return space;
			}
			default -> {
				return false;
			}
		}
	}

	private static boolean moving() {
		return game.equals("snake") || game.equals("tetro") || game.equals("flap") || game.equals("run");
	}

	private static int score() {
		return switch (game) {
			case "block" -> blocks.score;
			case "snake" -> snake.score;
			case "tetro" -> tetro.score;
			case "merge" -> merge.score;
			case "run" -> run.score();
			default -> flap.score;
		};
	}

	private static void soft() {
		if (tetro.soft()) dirty();
	}

	private static void drop() {
		tetro.drop();
		settled();
	}

	private static void hold() {
		tetro.hold();
		if (tetro.over) finish(tetro.score);
	}

	private static void resume() {
		paused = false;
		flapAt = runAt = 0;
		lastStep = System.currentTimeMillis();
	}

	static void game() {
		// these two fill the glass, and the title lies over them
		boolean over = ui.lie && playing && (game.equals("flap") || game.equals("run"));
		ui.shift(over ? 0 : 160, 0);
		title(Games.name(game), true);
		if (!playing) {
			menu();
			return;
		}
		switch (game) {
			case "block" -> block();
			case "snake" -> snake();
			case "tetro" -> tetro();
			case "jack" -> jack();
			case "merge" -> merge();
			case "flap" -> flying();
			case "run" -> running();
			default -> reaction();
		}
		if (over) {
			ui.base();
			ui.round(5, 19, ui.width(Games.name(game), 4) + 25, 22, 8, PANEL);
			title(Games.name(game), true);
		}
		ui.shift(over ? 80 : 0, -60);
		if (over()) {
			result(score());
		} else if (paused && moving()) {
			ui.round(28, 128, 104, 40, 10, 0xE82A2C33);
			ui.icon("play", 80, 141, 4, WHITE);
			ui.center(tr("resume"), 80, 155, 2.2, WHITE);
			if (ui.clicked(0, 44, 160, 256)) resume();
		}
	}

	private static void menu() {
		field(48, 167);
		ui.app(56, 50, 48, 48, 14, color(game));
		ui.icon(game, 80, 74, 10.5, WHITE);
		int best = Games.best(game);
		ui.center(best > 0 ? tr("record", points(game, best)) : tr("no_record"), 80, 105, 2.4, INK);
		double y = 117;
		for (String s : ui.wrap(tr("how." + game), 140, 2)) {
			ui.center(s, 80, y, 2, DIM);
			y += 8.5;
		}
		if (button(tr(started() ? "resume" : "play"), 80, 156, 92, accent())) {
			if (started()) {
				playing = true;
				resume();
			} else {
				begin();
			}
			return;
		}
		List<Games.Place> all = Games.ranking(game);
		beside(174, 44);
		ui.text(tr("friends_ranking"), 12, 174, 2.4, INK);
		ui.right(tr("see_all"), 148, 174.4, 2, accent());
		if (ui.clicked(100, 169, 56, 14)) {
			ranks(game, App.GAME);
			return;
		}
		if (all.isEmpty()) ui.text(tr("no_scores"), 12, 190, 2, DIM);
		places(all, 186, 180, 300, ui.lie ? 3 : 4);
	}

	private static void result(int score) {
		if (ui.lie) ui.fill(0x90000000);
		else ui.rect(0, 43, 160, 260, 0x90000000);
		ui.shift(80, -61);
		ui.round(18, 104, 124, 106, 14, PANEL);
		ui.center(tr(record ? "new_record" : "game_over"), 80, 114, 3, record ? GOLD : INK);
		ui.center(points(game, score), 80, 129, 7, INK);
		List<Games.Place> all = Games.ranking(game);
		for (int i = 0; i < all.size(); i++) if (all.get(i).id() == null) ui.center(tr("place", i + 1, all.size()), 80, 153, 2, DIM);
		if (button(tr("again"), 80, 174, 100, accent())) begin();
		else if (button(tr("ranking"), 80, 196, 100, FIELD)) ranks(game, App.GAME);
	}

	private static void figure(String key, String value, double cx, double y) {
		ui.center(tr(key), cx, y, 1.9, DIM);
		ui.center(value, cx, y + 8, 3.2, INK);
	}

	private static void cell(double x, double y, double size, int color) {
		double gap = size * 0.045;
		ui.app(x + gap, y + gap, size - gap * 2, size - gap * 2, size * 0.2, color);
	}

	// ---- blocks ----

	private static void block() {
		double x0 = 8, y0 = 66, size = 18;
		ui.center("" + blocks.score, 80, 48, 5, INK);
		ui.right(tr("record_short", Math.max(Games.best("block"), blocks.score)), 151, 51, 2, DIM);
		if (blocks.combo > 1) ui.text(tr("combo", blocks.combo), 9, 51, 2.2, GOLD);
		field(62, 214);
		Solo.Blocks.Piece held = picked >= 0 ? blocks.tray[picked] : null;
		int cx = 0, cy = 0;
		boolean fits = false;
		if (held != null) {
			cx = (int) Math.round((ui.mouseX - x0) / size - held.w() / 2.0);
			cy = (int) Math.round((ui.mouseY - y0) / size - held.h() / 2.0);
			fits = ui.hover(x0 - 6, y0 - 6, size * 8 + 12, size * 8 + 12) && blocks.fits(held, cx, cy);
			if ((ui.click || ui.release) && fits) {
				ui.click = false;
				blocks.place(picked, cx, cy);
				picked = -1;
				held = null;
				fits = false;
				CallClient.play(SoundEvents.WOOD_PLACE, 1.3F);
				if (blocks.lastLines > 0) {
					clearedAt = System.currentTimeMillis();
					CallClient.play(SoundEvents.AMETHYST_BLOCK_HIT, 1 + Math.min(8, blocks.combo) * 0.1F);
				}
				if (blocks.over) finish(blocks.score);
			}
		}
		ui.round(x0 - 3, y0 - 3, size * 8 + 6, size * 8 + 6, 6, PANEL);
		List<Integer> full = fits ? blocks.full(held, cx, cy) : List.of();
		for (int y = 0; y < 8; y++) {
			for (int x = 0; x < 8; x++) {
				double px = x0 + x * size, py = y0 + y * size;
				int c = blocks.field[y][x];
				boolean bright = full.contains(y) || full.contains(8 + x);
				if (c == 0) ui.round(px + 0.7, py + 0.7, size - 1.4, size - 1.4, 3, FIELD);
				else cell(px, py, size, bright ? 0xFFFFFFFF : TILES[c]);
			}
		}
		if (fits) for (int[] c : held.cells()) ui.round(x0 + (cx + c[0]) * size + 0.7, y0 + (cy + c[1]) * size + 0.7, size - 1.4, size - 1.4, 3, TILES[held.color()] & 0xFFFFFF | 0x80000000);
		long glow = System.currentTimeMillis() - clearedAt;
		if (glow < 480) ui.center(blocks.cleared ? tr("block.clear") : "+" + blocks.lastLines, 80, 130 - glow / 30.0, blocks.cleared ? 5 : 9, (int) (255 * (1 - glow / 480.0)) << 24 | GOLD & 0xFFFFFF);

		beside(222, 76);
		for (int i = 0; i < 3; i++) {
			Solo.Blocks.Piece p = blocks.tray[i];
			double sx = 6 + i * 50;
			ui.round(sx, 222, 48, 62, 8, i == picked ? FIELD : PANEL);
			if (p != null && i != picked) {
				double u = Math.min(9, Math.min(42.0 / p.w(), 50.0 / p.h())), left = sx + 24 - p.w() * u / 2, top = 253 - p.h() * u / 2;
				for (int[] c : p.cells()) cell(left + c[0] * u, top + c[1] * u, u, TILES[p.color()]);
			}
			if (ui.clicked(sx, 222, 48, 62)) picked = p == null || i == picked ? -1 : i;
		}
		field(62, 214);
		if (held != null && !fits && picked >= 0) {
			for (int[] c : held.cells()) cell(ui.mouseX + (c[0] - held.w() / 2.0) * size, ui.mouseY + (c[1] - held.h() / 2.0) * size, size, TILES[held.color()]);
		}
	}

	// ---- snake ----

	private static void snake() {
		double x0 = 8, y0 = 66, size = 9;
		ui.icon("snake", 17, 54, 3.4, GREEN);
		ui.text("" + snake.score, 25, 50.6, 3.4, INK);
		ui.right(tr("record_short", Math.max(Games.best("snake"), snake.score)), 151, 52, 2, DIM);
		field(62, 224);
		ui.round(x0 - 3, y0 - 3, Solo.Snake.W * size + 6, Solo.Snake.H * size + 6, 6, 0xFF4E8F3E);
		for (int y = 0; y < Solo.Snake.H; y++) for (int x = 0; x < Solo.Snake.W; x++) ui.rect(x0 + x * size, y0 + y * size, size, size, (x + y) % 2 == 0 ? 0xFFA9D751 : 0xFFA0CF48);
		if (snake.food != null) {
			double fx = x0 + (snake.food[0] + 0.5) * size, fy = y0 + (snake.food[1] + 0.5) * size;
			ui.disc(fx, fy + 0.4, 3.6, 0xFFE4472F);
			ui.line(fx, fy - 2.6, fx + 1.4, fy - 4.4, 1.1, 0xFF3C7A2C);
		}
		int[] before = null;
		for (int[] c : snake.body) {
			double cx = x0 + (c[0] + 0.5) * size, cy = y0 + (c[1] + 0.5) * size;
			if (before != null) ui.line(x0 + (before[0] + 0.5) * size, y0 + (before[1] + 0.5) * size, cx, cy, 6.6, 0xFF4169E0);
			before = c;
		}
		int[] head = snake.body.peekFirst();
		double hx = x0 + (head[0] + 0.5) * size, hy = y0 + (head[1] + 0.5) * size;
		ui.disc(hx, hy, 4.4, 0xFF4169E0);
		for (int s = -1; s <= 1; s += 2) {
			double ex = hx + snake.dx * 1.2 - snake.dy * 2.1 * s, ey = hy + snake.dy * 1.2 + snake.dx * 2.1 * s;
			ui.disc(ex, ey, 1.5, WHITE);
			ui.disc(ex + snake.dx * 0.5, ey + snake.dy * 0.5, 0.8, 0xFF16171A);
		}
		if (over()) return;
		beside(238, 88);
		if (pad("up", 80, 238)) snake.turn(0, -1);
		if (pad("back", 52, 261)) snake.turn(-1, 0);
		if (pad("right", 108, 261)) snake.turn(1, 0);
		if (pad("down", 80, 284)) snake.turn(0, 1);
		ui.center(tr("keys"), 80, 258.6, 1.8, DIM);
	}

	private static boolean pad(String icon, double cx, double cy) {
		return ui.roundButton(icon, cx, cy, 11.5, FIELD, INK) && !paused;
	}

	// ---- falling pieces ----

	private static void tetro() {
		double size = 10.4, x0 = 7, y0 = 48;
		field(45, 259);
		ui.round(x0 - 2, y0 - 2, size * 10 + 4, size * 20 + 4, 4, PANEL);
		for (int y = 0; y < 20; y++) {
			for (int x = 0; x < 10; x++) {
				int c = tetro.at(x, y);
				if (c == 0) ui.rect(x0 + x * size + 0.3, y0 + y * size + 0.3, size - 0.6, size - 0.6, HOVER);
				else cell(x0 + x * size, y0 + y * size, size, TILES[TETRO[c - 1]]);
			}
		}
		if (!tetro.over) {
			int color = TILES[TETRO[tetro.kind]], ghost = tetro.ghost();
			for (int[] c : Solo.Tetro.cells(tetro.kind, tetro.turn)) {
				double x = x0 + (tetro.x + c[0]) * size;
				if (ghost + c[1] >= 0) ui.outline(x + 1, y0 + (ghost + c[1]) * size + 1, size - 2, size - 2, 2, color & 0xFFFFFF | 0x90000000);
				if (tetro.y + c[1] >= 0) cell(x, y0 + (tetro.y + c[1]) * size, size, color);
			}
		}
		double cx = 135.5;
		ui.shift(52, 0);
		ui.round(116, 46, 39, 84, 7, PANEL);
		ui.center(tr("next"), cx, 51, 1.9, DIM);
		for (int i = 0; i < 3; i++) small(tetro.next(i), cx, 71 + i * 22, i == 0 ? 7 : 5.6);
		ui.shift(97, -88);
		ui.round(116, 134, 39, 34, 7, PANEL);
		ui.center(tr("held"), cx, 139, 1.9, DIM);
		if (tetro.held >= 0) small(tetro.held, cx, 156, 6);
		if (ui.clicked(116, 134, 39, 34) && !paused) hold();
		ui.shift(145, -128);
		figure("score", "" + tetro.score, cx, 176);
		figure("level", "" + tetro.level(), cx, 200);
		figure("rows", "" + tetro.lines, cx, 224);
		field(45, 259);
		if (System.currentTimeMillis() - featAt < 1600 && !tetro.feat.isEmpty()) {
			String what = tr("tetro." + tetro.feat);
			double w = ui.width(what, 2.6) + 12, mid = x0 + size * 5;
			ui.round(mid - w / 2, 92, w, tetro.combo > 0 ? 30 : 22, 7, 0xD02A2C33);
			ui.center(what, mid, 96, 2.6, WHITE);
			ui.center("+" + tetro.gained, mid, 105.5, 2.2, 0xFFF6C52C);
			if (tetro.combo > 0) ui.center(tr("combo", tetro.combo), mid, 113.5, 2, WHITE);
		}
		if (over()) return;
		beside(281, 147);
		if (pad("back", 19, 281)) tetro.move(-1);
		if (pad("right", 49.5, 281)) tetro.move(1);
		if (pad("turn", 80, 281)) tetro.rotate(1);
		if (pad("down", 110.5, 281)) soft();
		if (pad("drop", 141, 281)) drop();
	}

	private static void small(int kind, double cx, double cy, double size) {
		int[][] cells = Solo.Tetro.cells(kind, 0);
		double minX = 9, maxX = 0, minY = 9, maxY = 0;
		for (int[] c : cells) {
			minX = Math.min(minX, c[0]);
			maxX = Math.max(maxX, c[0] + 1);
			minY = Math.min(minY, c[1]);
			maxY = Math.max(maxY, c[1] + 1);
		}
		for (int[] c : cells) cell(cx + (c[0] - (minX + maxX) / 2) * size, cy + (c[1] - (minY + maxY) / 2) * size, size, TILES[TETRO[kind]]);
	}

	// ---- ores ----

	private static final String[] ORES = {"", "coal", "copper_ingot", "iron_ingot", "gold_ingot", "redstone", "lapis_lazuli", "emerald", "diamond", "amethyst_shard", "netherite_ingot", "nether_star", "totem_of_undying", "heart_of_the_sea", "echo_shard", "dragon_breath", "trident", "mace"};
	private static final int[] ORE = {0, 0xFF55585F, 0xFFC26B4A, 0xFFA9AEB8, 0xFFE3B233, 0xFFB3261E, 0xFF2B55B5, 0xFF1F9E54, 0xFF35B6C9, 0xFF8A5CD1, 0xFF4B3F44, 0xFF7C8FB5, 0xFFD9A521, 0xFF2A7FA8, 0xFF16394A, 0xFFC45FA8, 0xFF3F8F86, 0xFF5A5F6B};

	private static void merge() {
		double x0 = 8, y0 = 74, size = 36;
		ui.center(String.format("%,d", merge.score), 80, 48, 5, INK);
		ui.right(tr("record_short", String.format("%,d", Math.max(Games.best("merge"), merge.score))), 151, 51, 2, DIM);
		field(70, 222);
		ui.round(x0 - 3, y0 - 3, size * 4 + 6, size * 4 + 6, 8, PANEL);
		for (int i = 0; i < 16; i++) ui.round(x0 + i % 4 * size + 1.5, y0 + i / 4 * size + 1.5, size - 3, size - 3, 6, FIELD);
		long now = System.currentTimeMillis() - mergedAt;
		double t = Math.min(1, now / 100.0), pop = Math.clamp((now - 100) / 140.0, 0, 1);
		if (t < 1) {
			for (int[] s : merge.slides) {
				double ax = s[0] % 4, ay = s[0] / 4, bx = s[1] % 4, by = s[1] / 4;
				ore(s[2], x0 + (ax + (bx - ax) * t) * size, y0 + (ay + (by - ay) * t) * size, size, 1);
			}
		} else {
			for (int i = 0; i < 16; i++) {
				if (merge.cells[i] == 0) continue;
				double scale = merge.merged.contains(i) ? 1 + 0.14 * Math.sin(pop * Math.PI) : i == merge.spawned && merge.slides.size() > 0 ? 0.3 + 0.7 * pop : 1;
				ore(merge.cells[i], x0 + i % 4 * size, y0 + i / 4 * size, size, scale);
			}
		}
		// the way up, from coal to the totem
		int best = merge.richest();
		beside(233, 85);
		for (int i = 1; i <= Solo.Merge.TOP; i++) {
			double cx = 80 + (i - (Solo.Merge.TOP + 1) / 2.0) * 9;
			java.awt.image.BufferedImage img = Pictures.texture("item/" + ORES[i]);
			if (i <= best + 1 && img != null) ui.picture(img, cx - 4, 233, 8, 8);
			else ui.center("?", cx, 235, 2, DIM);
			if (i == best) ui.round(cx - 3, 244, 6, 1.4, 0.7, accent());
		}
		ui.center(tr("merge.hint"), 80, 262, 2, DIM);
		field(70, 222);
		if (over()) return;
		if (ui.click && ui.hover(0, 66, 160, 200)) {
			ui.click = false;
			swipeX = ui.mouseX;
			swipeY = ui.mouseY;
		} else if (ui.release && swipeX >= 0) {
			double dx = ui.mouseX - swipeX, dy = ui.mouseY - swipeY;
			swipeX = -1;
			if (Math.max(Math.abs(dx), Math.abs(dy)) > 7) merge(Math.abs(dx) > Math.abs(dy) ? (int) Math.signum(dx) : 0, Math.abs(dx) > Math.abs(dy) ? 0 : (int) Math.signum(dy));
		}
	}

	private static void ore(int kind, double x, double y, double size, double scale) {
		double s = (size - 3) * scale, cx = x + size / 2, cy = y + size / 2;
		ui.app(cx - s / 2, cy - s / 2, s, s, 6 * scale, ORE[kind]);
		java.awt.image.BufferedImage img = Pictures.texture("item/" + ORES[kind]);
		if (img != null) ui.picture(img, cx - s * 0.33, cy - s * 0.4, s * 0.66, s * 0.66);
		ui.center("" + (1 << kind), cx, cy + s * 0.3, 1.9 * scale, 0xE0FFFFFF);
	}

	// ---- the chicken ----

	private static final int PIG = 15;

	private static void flying() {
		double x0 = 6, y0 = 46, h = Solo.Flap.H, s = (ui.h - 29.5) / (h + 20), w = ui.lie ? ui.w / s : Solo.Flap.W;
		ui.view(-x0 * s, 17 - y0 * s, s);
		flap.seen = w;
		if (ui.clicked(0, 43, w + 12, 258) && !over()) {
			if (paused) resume();
			flap();
		}
		ui.clip(x0, y0, w, h + 20);
		boolean late = flap.score / 10 % 2 == 1; // evening every ten columns
		ui.gradient(x0, y0, w, h, late ? 0xFF2C2F6E : 0xFF6DB3F2, late ? 0xFFE58A5F : 0xFFCBE8FF);
		int clouds = ui.lie ? 9 : 4;
		for (int i = 0; i < clouds; i++) {
			double cx = x0 + Math.floorMod((long) (i * 61 - flap.way * 0.25), (long) w + 52) - 30, cy = y0 + 24 + i * 23 % 70;
			ui.round(cx, cy, 30, 8, 2, 0x90FFFFFF);
			ui.round(cx + 7, cy - 5, 15, 8, 2, 0x90FFFFFF);
		}
		java.awt.image.BufferedImage log = Pictures.texture("block/" + (late ? "warped_stem" : "oak_log")), grass = Pictures.texture("block/grass_block_side");
		double tile = Solo.Flap.WIDE;
		for (double[] c : flap.columns) {
			double top = c[1] - Solo.Flap.GAP / 2, low = c[1] + Solo.Flap.GAP / 2;
			for (double y = top - tile; y > -tile; y -= tile) block(log, x0 + c[0], y0 + y, tile);
			for (double y = low; y < h; y += tile) block(log, x0 + c[0], y0 + y, tile);
			ui.rect(x0 + c[0] - 1.5, y0 + top - 4, tile + 3, 4, 0xFF4F9A3A);
			ui.rect(x0 + c[0] - 1.5, y0 + low, tile + 3, 4, 0xFF4F9A3A);
		}
		for (int i = 0; i < w / 20 + 1; i++) block(grass, x0 - flap.way % 20 + i * 20, y0 + h, 20);
		bird(x0 + Solo.Flap.AT, y0 + flap.y, flap.score >= PIG);
		ui.unclip();
		double mid = ui.w / 2;
		ui.center("" + flap.score, mid, ui.lie ? 24 : 54, 8, WHITE);
		if (!flap.flying) {
			ui.round(mid - 50, low(172) + (ui.lie ? 75 : 0), 100, 20, 9, 0xD02A2C33);
			ui.center(tr("flap.start"), mid, low(179.6) + (ui.lie ? 75 : 0), 2.2, WHITE);
		}
		String record = tr("record_short", Math.max(Games.best("flap"), flap.score));
		if (ui.lie) ui.right(record, ui.w - 6, 22, 2, WHITE);
		else ui.center(record, 80, 287, 2, DIM);
	}

	private static void block(java.awt.image.BufferedImage img, double x, double y, double size) {
		if (img != null) ui.picture(img, x, y, size, size);
		else ui.rect(x, y, size, size, 0xFF7A5A36);
	}

	private static void bird(double x, double y, boolean pig) {
		int skin = pig ? 0xFFF0A5A2 : 0xFFF7F7F5, shade = pig ? 0xFFDB8482 : 0xFFD9D9D6;
		double wing = flap.speed < 0 ? -3.4 : 0.6;
		ui.rect(x - 7, y - 3.5, 12, 8, skin);
		ui.rect(x + 1, y - 8.5, 7, 7.5, skin);
		ui.rect(x + 5, y - 6.8, 1.8, 1.8, 0xFF1D1F25);
		if (pig) {
			ui.rect(x + 7, y - 5, 3, 3.2, shade);
			ui.rect(x + 8.8, y - 4.2, 0.9, 1.4, 0xFF9E4C4A);
			ui.rect(x - 8.6, y - 2, 1.8, 1.6, shade);
		} else {
			ui.rect(x + 8, y - 5.4, 3.2, 2, 0xFFF0A21E);
			ui.rect(x + 7, y - 3.2, 1.8, 2.2, 0xFFD23A32);
		}
		ui.rect(x - 5, y + wing, 7.4, 3.4, pig ? 0xFFFFFFFF : shade);
		ui.rect(x - 4, y + 4.5, 1.4, 2.6, pig ? shade : 0xFFF0A21E);
		ui.rect(x + 1.4, y + 4.5, 1.4, 2.6, pig ? shade : 0xFFF0A21E);
	}

	// ---- the race on the rails ----

	private static final double BACK = 3.6, F = 86, EYE = 5.0, LANE = 1.6, SKYLINE = 112;
	/** For each world: sky above, sky below, ground, ground 2, bed of the rails, sleepers. */
	private static final int[][] WORLDS = {{0xFF5FA8F0, 0xFFD3ECFF, 0xFF6DB04A, 0xFF63A443, 0xFF8D8A86, 0xFF6B4F33}, {0xFF2A0707, 0xFF8E2A16, 0xFF6E2B2A, 0xFF642524, 0xFF4B3A3C, 0xFF2F1D22}, {0xFF08060F, 0xFF2B2140, 0xFFDCDDA0, 0xFFD0D193, 0xFF8E8BA0, 0xFF4B3A63}};
	private static final String[][] SCENERY = {{"block/oak_log", "block/oak_leaves"}, {"block/crimson_stem", "block/nether_wart_block"}, {"block/obsidian", "block/purpur_block"}};
	static Solo.Run run;
	private static long runAt;

	private static double sx(double x, double d) {
		return 80 + x * F / d;
	}

	private static double sy(double y, double d) {
		return SKYLINE + (EYE - y) * F / d;
	}

	private static int shade(int argb, double k) {
		int r = (int) Math.min(255, (argb >> 16 & 255) * k), g = (int) Math.min(255, (argb >> 8 & 255) * k), b = (int) Math.min(255, (argb & 255) * k);
		return argb & 0xFF000000 | r << 16 | g << 8 | b;
	}

	/** A flat piece of ground between two distances. */
	private static void ground(double x0, double x1, double near, double far, int argb) {
		ui.poly(argb, sx(x0, near), sy(0, near), sx(x1, near), sy(0, near), sx(x1, far), sy(0, far), sx(x0, far), sy(0, far));
	}

	/** A box that stands on the ground: top, the side that can be seen, front. */
	private static void box(double x0, double x1, double y0, double y1, double near, double far, int argb, java.awt.image.BufferedImage front) {
		near = Math.max(near, 0.9);
		if (far <= near) return;
		if (y1 < EYE) ui.poly(shade(argb, 1.18), sx(x0, near), sy(y1, near), sx(x1, near), sy(y1, near), sx(x1, far), sy(y1, far), sx(x0, far), sy(y1, far));
		if (x0 > 0) ui.poly(shade(argb, 0.7), sx(x0, near), sy(y0, near), sx(x0, near), sy(y1, near), sx(x0, far), sy(y1, far), sx(x0, far), sy(y0, far));
		if (x1 < 0) ui.poly(shade(argb, 0.7), sx(x1, near), sy(y0, near), sx(x1, near), sy(y1, near), sx(x1, far), sy(y1, far), sx(x1, far), sy(y0, far));
		double a = sx(x0, near), t = sy(y1, near), w = sx(x1, near) - a, h = sy(y0, near) - t;
		if (front != null) ui.picture(front, a, t, w, h);
		else ui.rect(a, t, w, h, argb);
	}

	private static void running() {
		// a phone that lies sees more of the land at both sides
		double zoom = (ui.h - 29.5) / 236, half = ui.lie ? ui.w / 2 / zoom : 74, side = 80 - half;
		ui.view(ui.w / 2 - 80 * zoom, 17 - 46 * zoom, zoom);
		if (ui.click && ui.hover(side, 43, half * 2, 258) && !over()) {
			ui.click = false;
			if (paused) resume();
			swipeX = ui.mouseX;
			swipeY = ui.mouseY;
		} else if (ui.release && swipeX >= 0) {
			double dx = ui.mouseX - swipeX, dy = ui.mouseY - swipeY;
			swipeX = -1;
			if (Math.max(Math.abs(dx), Math.abs(dy)) > 7) {
				if (Math.abs(dx) > Math.abs(dy)) steer((int) Math.signum(dx), 0);
				else steer(0, (int) Math.signum(dy));
			}
		}
		int world = (int) (run.way / 600) % 3;
		int[] c = WORLDS[world];
		ui.clip(side, 46, half * 2, 236);
		ui.gradient(side, 46, half * 2, SKYLINE - 45, c[0], c[1]);
		int more = ui.lie ? 3 : 1;
		if (world == 0) for (int i = 0; i < 3 * more; i++) ui.round(side + 10 + i * 48 + Math.sin(i * 9) * 8, 60 + i * 17 % 30, 28, 7, 2, 0xA0FFFFFF);
		else if (world == 2) for (int i = 0; i < 30 * more; i++) ui.rect(side + 2 + i * 53 % (half * 2 - 4), 48 + i * 37 % 60, 0.7, 0.7, 0xB0FFFFFF);
		ui.rect(side, SKYLINE - 3, half * 2, 180, shade(c[2], 0.85));
		double far = Solo.Run.AHEAD - 6;
		int first = (int) Math.floor((run.way - BACK) / 4);
		for (int i = first + 16; i >= first; i--) {
			double near = Math.max(0.9, i * 4 - run.way + BACK), end = Math.min(far, i * 4 + 4 - run.way + BACK);
			if (end > near) ground(-40, 40, near, end, c[(i & 1) == 0 ? 2 : 3]);
		}
		ground(-LANE * 1.55, LANE * 1.55, 0.9, far, c[4]);
		int tie = (int) Math.floor(run.way - BACK) + 1;
		for (int i = tie + 20; i >= tie; i--) {
			double d = i - run.way + BACK;
			if (d > 0.9 && (d < 11 || (i & 1) == 0)) for (int l = -1; l <= 1; l++) ground(l * LANE - 0.6, l * LANE + 0.6, d, d + 0.35, c[5]);
		}
		for (int l = -1; l <= 1; l++) for (int s = -1; s <= 1; s += 2) ground(l * LANE + s * 0.42 - 0.05, l * LANE + s * 0.42 + 0.05, 0.9, far, 0xFFC9CDD4);

		// everything that stands, the farthest first
		java.util.TreeMap<Double, Runnable> things = new java.util.TreeMap<>(java.util.Comparator.reverseOrder());
		java.awt.image.BufferedImage trunk = Pictures.texture(SCENERY[world][0]), crown = Pictures.texture(SCENERY[world][1]);
		int tree = (int) Math.floor((run.way - 1) / 7);
		for (int i = tree; i < tree + 8; i++) {
			for (int s = -1; s <= 1; s += 2) {
				double d = i * 7 + (s > 0 ? 3.1 : 0) - run.way + BACK, x = s * (4.6 + Math.floorMod(i * 31 + s, 5) * 0.5), high = 2 + Math.floorMod(i * 17 + s, 3) * 0.6;
				if (d < 1.6) continue;
				things.put(d + s * 1e-4, () -> {
					box(x - 0.4, x + 0.4, 0, high, d + 0.6, d + 1.4, world == 0 ? 0xFF6B5334 : c[5], trunk);
					// leaves have holes: something dark behind them
					box(x - 1.2, x + 1.2, high, high + 2, d, d + 2, world == 0 ? 0xFF3F7A2C : world == 1 ? 0xFF7A0F10 : 0xFFA97BA9, null);
					if (world != 0 && crown != null) ui.picture(crown, sx(x - 1.2, d), sy(high + 2, d), 2.4 * F / d, 2 * F / d);
				});
			}
		}
		java.awt.image.BufferedImage hay = Pictures.texture("block/hay_block_side"), planks = Pictures.texture("block/red_wool"), engine = Pictures.texture("block/furnace_front_on"), iron = Pictures.texture("block/iron_block");
		for (Solo.Run.Block b : run.blocks) {
			double d = b.z - run.way + BACK, x = b.lane * LANE;
			if (d > far || d + b.length < 0.95) continue;
			things.put(d + b.lane * 1e-5, () -> {
				switch (b.kind) {
					case Solo.Run.FENCE -> box(x - 0.68, x + 0.68, 0, 0.85, d, d + 0.8, 0xFFC9A227, hay);
					case Solo.Run.GATE -> {
						box(x - 0.74, x - 0.6, 0, 2.3, d, d + 0.25, 0xFF6B4F33, null);
						box(x + 0.6, x + 0.74, 0, 2.3, d, d + 0.25, 0xFF6B4F33, null);
						box(x - 0.74, x + 0.74, 1.25, 2.3, d, d + 0.25, 0xFFB3312C, planks);
						if (d > 0.9) ui.center("↓", sx(x, d), sy(2.0, d), 7.0 / d * 3.2, WHITE);
					}
					default -> {
						box(x - 0.7, x + 0.7, 0.15, 2.4, d, Math.min(d + b.length, far), 0xFF8B9099, d > 0.9 ? iron : null);
						double w = 1.0 * F / d;
						if (d > 0.9 && engine != null) ui.picture(engine, sx(x, d) - w / 2, sy(1.75, d), w, w);
						for (double seam = 3; seam < b.length; seam += 3) {
							double e = d + seam;
							if (e > 0.95 && e < far) ui.poly(0xFF5B606A, sx(x - 0.7, e), sy(2.4, e), sx(x + 0.7, e), sy(2.4, e), sx(x + 0.7, e + 0.3), sy(2.4, e + 0.3), sx(x - 0.7, e + 0.3), sy(2.4, e + 0.3));
						}
					}
				}
			});
		}
		java.awt.image.BufferedImage gem = Pictures.texture("item/emerald"), totem = Pictures.texture("item/totem_of_undying");
		int n = 0;
		for (Solo.Run.Prize p : run.prizes) {
			double d = p.z - run.way + BACK, x = p.lane * LANE;
			n++;
			if (d < 1 || d > far) continue;
			things.put(d + 1e-3 + n * 1e-7, () -> {
				double w = (p.kind == Solo.Run.EMERALD ? 0.6 : 0.95) * F / d, cy = sy(p.y + 0.35 + (p.kind == Solo.Run.EMERALD ? 0 : Math.sin(run.time * 5) * 0.12), d);
				if (p.kind == Solo.Run.MAGNET) magnet(sx(x, d), cy, w);
				else if (p.kind == Solo.Run.TOTEM && totem != null) ui.picture(totem, sx(x, d) - w / 2, cy - w / 2, w, w);
				else if (gem != null) ui.picture(gem, sx(x, d) - w / 2, cy - w / 2, w, w);
			});
		}
		things.put(BACK, () -> runner(sx(run.x * LANE, BACK), run.y));
		things.values().forEach(Runnable::run);
		if (run.stumble > 0 || run.over) creeper(sx(run.x * LANE * 0.7, 2.9), 281 + Math.max(0, 4 - run.stumble) * 6 * (run.over ? 0 : 1));
		ui.unclip();
		ui.shift(80, -28);

		// score above, helps below
		ui.round(50, 50, 60, 15, 7, 0x90101116);
		ui.center(String.format("%,d", run.score()), 80, 52.6, 3.6, WHITE);
		ui.round(116, 50, 34, 15, 7, 0x90101116);
		if (gem != null) ui.picture(gem, 119, 52.5, 10, 10);
		ui.text("" + run.emeralds, 131, 54.6, 2.4, WHITE);
		double hx = ui.lie ? 156 : 12;
		if (run.totem && totem != null) {
			ui.picture(totem, hx, 51, 13, 13);
			hx += 16;
		}
		if (run.magnet > 0) {
			magnet(hx + 6, 57, 11);
			ui.round(hx, 65, 12 * run.magnet / 9, 1.6, 0.8, 0xFFE4472F);
		}
		ui.shift(80, -123);
		if (run.way < 22) {
			ui.round(22, 246, 116, 20, 9, 0xD02A2C33);
			ui.center(tr("run.hint"), 80, 253.6, 2, WHITE);
		}
		if (!ui.lie) ui.center(tr("record_short", String.format("%,d", Math.max(Games.best("run"), run.score()))), 80, 288, 2, DIM);
	}

	private static void magnet(double cx, double cy, double w) {
		double a = w * 0.3;
		ui.round(cx - w / 2, cy - w / 2, a, w, a * 0.2, 0xFFD5322B);
		ui.round(cx + w / 2 - a, cy - w / 2, a, w, a * 0.2, 0xFFD5322B);
		ui.round(cx - w / 2, cy + w / 2 - a, w, a, a * 0.4, 0xFFD5322B);
		ui.rect(cx - w / 2, cy - w / 2, a, w * 0.25, 0xFFE8EAEE);
		ui.rect(cx + w / 2 - a, cy - w / 2, a, w * 0.25, 0xFFE8EAEE);
	}

	/** The player's own skin, seen from behind. */
	private static void runner(double cx, double y) {
		double u = F / BACK / 16, floor = sy(0, BACK), foot = floor - y * F / BACK;
		ui.round(cx - 9 * u, floor - 2 * u, 18 * u, 4 * u, 2 * u, 0x50000000);
		if (run.ghost > 0 && (int) (run.ghost * 10) % 2 == 0) return;
		var player = net.minecraft.client.Minecraft.getInstance().player;
		if (player == null) return;
		Pictures.Behind me = Pictures.behind(worn != null ? worn : player.getSkin());
		double arm = me.arm() * u;
		if (run.roll > 0) {
			// rolled up in a ball
			double k = Math.sin(run.roll * 20) * 1.5 * u;
			ui.picture(me.leftLeg(), cx - 4 * u, foot - 9 * u + k, 4 * u, 9 * u - k);
			ui.picture(me.rightLeg(), cx, foot - 9 * u + k, 4 * u, 9 * u - k);
			ui.picture(me.leftArm(), cx - 4 * u - arm, foot - 10 * u, arm, 8 * u);
			ui.picture(me.rightArm(), cx + 4 * u, foot - 10 * u, arm, 8 * u);
			ui.picture(me.body(), cx - 4 * u, foot - 11 * u, 8 * u, 7 * u);
			ui.picture(me.top(), cx - 4 * u, foot - 14 * u - k, 8 * u, 6 * u);
			return;
		}
		double s = run.air >= 0 ? 0.8 : Math.sin(run.time * 15), lift = 3.2 * u;
		double a = Math.max(0, s) * lift, b = Math.max(0, -s) * lift;
		// the body hides the top of a raised leg
		ui.picture(me.leftLeg(), cx - 4 * u, foot - 12 * u - a, 4 * u, 12 * u);
		ui.picture(me.rightLeg(), cx, foot - 12 * u - b, 4 * u, 12 * u);
		ui.picture(me.body(), cx - 4 * u, foot - 24 * u, 8 * u, 12 * u);
		ui.picture(me.leftArm(), cx - 4 * u - arm, foot - 24 * u - b, arm, 12 * u);
		ui.picture(me.rightArm(), cx + 4 * u, foot - 24 * u - a, arm, 12 * u);
		ui.picture(me.head(), cx - 4 * u, foot - 32 * u, 8 * u, 8 * u);
	}

	/** Another skin for the runner; only the tests use it. */
	static net.minecraft.world.entity.player.PlayerSkin worn;

	/** The one who runs after us, when we lose time. */
	private static void creeper(double cx, double foot) {
		double u = 1.7;
		int green = 0xFF4FA83D, dark = 0xFF3C8530;
		double s = Math.sin(run.time * 16) * u;
		ui.rect(cx - 4 * u, foot - 5 * u - s, 4 * u, 6 * u, dark);
		ui.rect(cx, foot - 5 * u + s, 4 * u, 6 * u, dark);
		ui.rect(cx - 4 * u, foot - 15 * u, 8 * u, 11 * u, green);
		ui.rect(cx - 4.4 * u, foot - 23.6 * u, 8.8 * u, 8.8 * u, 0xFF5DBB49);
		for (int i = 0; i < 7; i++) ui.rect(cx - 4 * u + i * 3 % 7 * u, foot - 23 * u + i * 5 % 8 * u, u, u, i % 2 == 0 ? dark : 0xFF7CCB6A);
	}

	private static void steer(int dx, int dy) {
		if (dx != 0) {
			run.side(dx);
		} else if (dy < 0) {
			if (run.air < 0) CallClient.play(SoundEvents.SLIME_JUMP_SMALL, 1.5F);
			run.jump();
		} else {
			run.duck();
		}
	}

	private static void race() {
		long now = System.nanoTime();
		double dt = runAt == 0 ? 0 : Math.min(0.1, (now - runAt) / 1.0e9);
		runAt = now;
		run.picked = run.bumps = run.saved = run.power = 0;
		for (int n = (int) Math.ceil(dt / 0.008); n > 0; n--) run.step(dt / Math.ceil(dt / 0.008));
		if (run.picked > 0) CallClient.play(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.3F + run.emeralds % 8 * 0.08F);
		if (run.power > 0) CallClient.play(SoundEvents.PLAYER_LEVELUP, 1.7F);
		if (run.bumps > 0) CallClient.play(SoundEvents.CREEPER_PRIMED, 1.2F);
		if (run.saved > 0) CallClient.play(SoundEvents.TOTEM_USE, 1.2F);
		if (run.over) {
			CallClient.play(SoundEvents.ANVIL_LAND, 1.4F);
			finish(run.score());
		}
	}

	// ---- reaction ----

	private static int[] times = new int[5];
	/** Light: 0 ready, 1 red, 2 green, 3 too early, 4 result of a round, 5 end. */
	private static int round, light;
	private static long greenAt, shownAt;

	private static void react() {
		switch (light) {
			case 0, 3, 4 -> {
				light = 1;
				greenAt = System.nanoTime() + (1200 + RANDOM.nextInt(2600)) * 1_000_000L;
			}
			case 1 -> light = 3;
			case 2 -> {
				if (shownAt == 0) return;
				times[round++] = (int) Math.max(1, (pressedAt - shownAt) / 1_000_000);
				light = round < 5 ? 4 : 5;
				if (light == 5) finish(average());
			}
			default -> begin();
		}
	}

	private static int average() {
		int sum = 0;
		for (int i = 0; i < round; i++) sum += times[i];
		return round == 0 ? 0 : sum / round;
	}

	private static void reaction() {
		field(44, 238);
		if (light != 5 && ui.clicked(0, 43, 160, 258)) react();
		int color = light == 1 ? 0xFFC93A3A : light == 2 ? 0xFF35B65E : light == 3 ? 0xFFE08A1E : 0xFF2B6FE0;
		ui.round(6, 46, 148, 190, 12, color);
		if (light == 2 && shownAt == 0) shownAt = System.nanoTime();
		String big = switch (light) {
			case 1 -> tr("react.wait");
			case 2 -> tr("react.now");
			case 3 -> tr("react.early");
			case 4 -> times[round - 1] + " ms";
			case 5 -> average() + " ms";
			default -> tr("react.ready");
		};
		ui.icon(light == 1 ? "timer" : light == 3 ? "cross" : "bolt", 80, 100, 9, WHITE);
		ui.center(ui.trim(big, 140, 6), 80, 130, 6, WHITE);
		if (light == 5) ui.center(tr(record ? "new_record" : "react.average"), 80, 152, 2.6, WHITE);
		else ui.center(tr(light == 1 ? "react.hold" : light == 2 ? "react.press" : "react.start"), 80, 152, 2.2, WHITE);
		beside(242, 60);
		for (int i = 0; i < 5; i++) {
			double cx = 22 + i * 29;
			ui.round(cx - 13, 242, 26, 20, 6, i < round ? FIELD : PANEL);
			ui.center(i < round ? "" + times[i] : "-", cx, 249.4, 2.2, i < round ? INK : DIM);
		}
		if (light != 5) return;
		if (button(tr("again"), 44, 282, 64, accent())) begin();
		else if (button(tr("ranking"), 116, 282, 64, FIELD)) ranks(game, App.GAME);
	}

	// ---- black jack ----

	private static void jack() {
		field(44, 236);
		ui.round(5, 45, 150, 190, 12, 0xFF1D6B45);
		ui.center(tr("jack.rule"), 80, 134, 1.8, 0x90FFFFFF);
		ui.center(tr("jack.rule2"), 80, 141, 1.8, 0x90FFFFFF);
		int n = jack.hands.size();
		if (n > 0) {
			hand(jack.dealer, 80, 60, 134, 1, jack.playing);
			ui.text(tr("jack.dealer") + (jack.playing ? "" : "  " + Solo.Jack.total(jack.dealer)), 13, 51, 2.2, WHITE);
			if (n == 1) ui.text(tr("jack.you") + "  " + Solo.Jack.total(jack.hands.getFirst().cards), 13, 152, 2.2, WHITE);
			for (int i = 0; i < n; i++) {
				Solo.Jack.Hand h = jack.hands.get(i);
				double w = 144.0 / n, cx = 8 + w * (i + 0.5), k = n == 1 ? 1 : n == 2 ? 0.86 : 0.64;
				boolean now = jack.playing && i == jack.at;
				if (n > 1) {
					ui.round(cx - w / 2 + 1, 150, w - 2, 82, 6, now ? 0x50FFFFFF : 0x20000000);
					ui.center("" + Solo.Jack.total(h.cards), cx, 153, 2.4, WHITE);
					ui.center(h.outcome.isEmpty() ? "" + h.bet : ui.trim(tr("jack." + h.outcome), w - 4, 1.9), cx, 222.5, 1.9, h.outcome.isEmpty() ? 0xC0FFFFFF : h.outcome.equals("win") ? 0xFFF6C52C : WHITE);
				}
				if (n < 3) hand(h.cards, cx, 162, n == 1 ? 134 : w - 6, k, false);
				else for (int j = 0, all = h.cards.size(); j < all; j++) hand(h.cards.subList(j, j + 1), cx, 160.5 + j * Math.min(11, 23.0 / Math.max(1, all - 1)), w, k, false); // one below the other
			}
		}
		if (!jack.playing && n > 0) {
			String how = n == 1 ? tr("jack." + jack.hands.getFirst().outcome) : tr(jack.won > 0 ? "jack.win" : jack.won < 0 ? "jack.lose" : "jack.push");
			String s = how + (jack.won == 0 ? "" : jack.won > 0 ? "  +" + jack.won : "  " + jack.won);
			double w = ui.width(s, 3) + 18;
			ui.round(80 - w / 2, 118, w, 15, 7, jack.won > 0 ? GOLD : 0xE02A2C33);
			ui.center(s, 80, 122.4, 3, WHITE);
		}
		beside(241, 52);
		double size = jack.chips < 100_000 ? 2.6 : 2;
		boolean raised = !jack.playing && jack.chips >= 10 && bet > 10;
		ui.text(tr("jack.chips", jack.chips), 12, 241, size, INK);
		ui.right(tr("jack.bet", jack.playing ? jack.bets() : Math.min(bet, jack.chips)) + (raised ? "  ×" : ""), 148, 241, size, accent());
		if (raised && ui.clicked(82, 237, 70, 14)) bet = 10;
		if (jack.asking) {
			ui.center(tr("jack.insurance", jack.hand().bet / 2), 80, 254, 2.2, INK);
			if (button(tr("jack.yes"), 44, 276, 62, GREEN)) jack.insure(true);
			else if (button(tr("jack.no"), 116, 276, 62, FIELD)) jack.insure(false);
			else return;
			settle();
			return;
		}
		if (jack.playing) {
			boolean twice = jack.canDouble(), split = jack.canSplit();
			if (button(tr("jack.hit"), 44, 262, 68, GREEN)) jack.hit();
			else if (button(tr("jack.stand"), 116, 262, 68, RED)) jack.stand();
			else if (button(tr("jack.double"), 44, 283, 68, twice ? accent() : FIELD) && twice) jack.twice();
			else if (button(tr("jack.split"), 116, 283, 68, split ? accent() : FIELD) && split) jack.split();
			else return;
			CallClient.play(SoundEvents.BOOK_PAGE_TURN, 1.4F);
			settle();
			return;
		}
		if (jack.chips < 10) {
			if (button(tr("jack.refill"), 80, 273, 120, accent())) {
				jack.chips = Solo.Jack.START;
				settle();
			}
			return;
		}
		bet = Math.clamp(bet, 10, jack.chips);
		// the more one has, the larger the chips
		int unit = 1;
		while (jack.chips / unit >= 10_000) unit *= 10;
		int[] chips = {10 * unit, 50 * unit, 100 * unit, 500 * unit};
		for (int i = 0; i < 4; i++) {
			double cx = 19 + i * 24;
			ui.disc(cx, 273, 10.5, new int[] {0xFF3D7DF6, 0xFFC93A3A, 0xFF2B2D33, 0xFF7C4DE0}[i]);
			ui.ring(cx, 273, 8, 1, 0x90FFFFFF);
			ui.center(chips[i] < 1000 ? "" + chips[i] : chips[i] < 1_000_000 ? chips[i] / 1000 + "K" : chips[i] / 1_000_000 + "M", cx, 270.6, 2, WHITE);
			if (ui.clicked(cx - 11, 262, 22, 22)) bet = Math.min(jack.chips, bet + chips[i]);
		}
		if (button(tr("jack.deal"), 130, 273, 44, GREEN)) {
			jack.deal(bet);
			CallClient.play(SoundEvents.BOOK_PAGE_TURN, 1.1F);
			settle();
		}
	}

	private static void settle() {
		Games.state.chips = jack.chips;
		if (!jack.playing && jack.won > 0) {
			CallClient.play(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.2F);
			Games.score("jack", jack.chips);
		}
		Games.save();
	}

	private static void hand(List<Integer> cards, double mid, double y, double room, double k, boolean hidden) {
		double w = 40 * k, h = 56 * k, step = cards.size() < 2 ? 0 : Math.min(w + 4, (room - w) / (cards.size() - 1)), x = mid - (step * (cards.size() - 1) + w) / 2;
		for (int i = 0; i < cards.size(); i++, x += step) {
			ui.round(x + 0.6, y + 1, w, h, 5 * k, 0x50000000);
			if (hidden && i == 1) {
				ui.round(x, y, w, h, 5 * k, 0xFFF4F5F7);
				ui.round(x + 2.5, y + 2.5, w - 5, h - 5, 3.4, 0xFF2B5FD0);
				ui.ring(x + w / 2, y + h / 2, 9, 1.6, 0x80FFFFFF);
				continue;
			}
			int c = cards.get(i), suit = Solo.Jack.suit(c), rank = Solo.Jack.rank(c), ink = suit % 2 == 1 ? 0xFFD03434 : 0xFF1D1F25;
			ui.round(x, y, w, h, 5 * k, 0xFFFDFDFB);
			ui.outline(x, y, w, h, 5 * k, 0x30000000);
			String name = rank == 1 ? "A" : rank == 11 ? "J" : rank == 12 ? "Q" : rank == 13 ? "K" : "" + rank;
			ui.text(name, x + 4 * k, y + 5 * k, 3.4 * k, ink);
			ui.icon("suit" + suit, x + 7.4 * k, y + 19 * k, 2.4 * k, ink);
			ui.icon("suit" + suit, x + w / 2 + 3 * k, y + h / 2 + 7 * k, 6.6 * k, ink);
		}
	}
}
