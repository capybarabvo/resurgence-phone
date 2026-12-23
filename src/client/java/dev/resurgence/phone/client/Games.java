package dev.resurgence.phone.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvents;

/**
 * Records, rankings and matches. Challenges travel only on the direct link between the two friends. Each phone keeps the
 * whole match and checks every move of the other one; whoever was away gets what is missing at the next connection.
 */
final class Games {
	private Games() {}

	static final String[] SOLO = {"block", "snake", "tetro", "react", "jack", "merge", "flap", "run"}, DUELS = {"chess", "four", "ttt"};
	static final String[] ALL = {"block", "run", "chess", "jack", "snake", "tetro", "ttt", "four", "react", "merge", "flap"};
	static final int MAX_MOVES = 6000;
	private static final int MAX_OFFERS = 5, MAX_RUNNING = 60, KEEP = 25;

	enum Stage { ASKED, OFFERED, ACTIVE, OVER }

	static final class Match {
		String id = "", game = "", with = "";
		/** How it ended when nobody won on the board: declined, cancelled, left (by me), given (by the friend), gone. */
		String end = "";
		Stage stage = Stage.ACTIVE;
		/** I make the first move. */
		boolean first;
		boolean unsent;
		int level;
		long time;
		/** 0 for the rules of the first version. */
		int rules;
		/** Minutes for each player, 0 without a clock, and seconds added after each move. */
		int minutes, add;
		/** Milliseconds left to me and to the other one, and when the present turn began (0: the clocks stand still). */
		long mine, theirs, since;
		/** Who has offered a draw: 0 nobody, 1 me, 2 the friend; and at which move I last did. */
		int draw, drawAt = -9;
		List<Integer> moves = new ArrayList<>();
		transient Duel board;
		transient long moved;
		/** Chess moves decided before the friend has played. */
		transient List<Integer> planned = new ArrayList<>();
		private transient boolean answering;
		private transient int men;
	}

	static final class State {
		Map<String, Integer> best = new HashMap<>();
		Map<String, Map<String, Integer>> friends = new HashMap<>();
		/** Contact/game to won, lost, drawn. */
		Map<String, int[]> record = new HashMap<>();
		List<Match> matches = new ArrayList<>();
		int chips = Solo.Jack.START;
	}

	static State state = new State();
	private static boolean thinking;
	private static final Random RANDOM = new Random();
	private static final ExecutorService THINKER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Resurgence Phone games");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		return t;
	});

	static void load() {
		state = Store.read(Store.root().resolve("games.json"), State.class, new State());
		state.matches.removeIf(m -> m == null || m.id == null || m.stage == null || m.moves == null || board(m) == null);
	}

	static void save() {
		Store.write(Store.root().resolve("games.json"), state);
	}

	static boolean isDuel(String game) {
		return List.of(DUELS).contains(game);
	}

	// ---- points ----

	/** In the reaction test the smaller number is better. */
	static boolean better(String game, int a, int b) {
		return game.equals("react") ? a < b : a > b;
	}

	static int best(String game) {
		return state.best.getOrDefault(game, 0);
	}

	/** Keeps a result; true when it is a new record. */
	static boolean score(String game, int value) {
		int old = best(game);
		if (value <= 0 || old > 0 && !better(game, value, old)) return false;
		state.best.put(game, value);
		save();
		for (String id : Store.book.contacts.keySet()) Friends.scores(UUID.fromString(id), state.best);
		return true;
	}

	record Place(UUID id, String name, int score) {}

	/** Me (without id) and the contacts who have played, best first. */
	static List<Place> ranking(String game) {
		List<Place> out = new ArrayList<>();
		if (best(game) > 0) out.add(new Place(null, Minecraft.getInstance().getUser().getName(), best(game)));
		Store.book.contacts.forEach((id, c) -> {
			int s = state.friends.getOrDefault(id, Map.of()).getOrDefault(game, 0);
			if (s > 0) out.add(new Place(UUID.fromString(id), c.name, s));
		});
		out.sort((a, b) -> a.score == b.score ? 0 : better(game, a.score, b.score) ? -1 : 1);
		return out;
	}

	static void onScores(UUID from, Store.Contact c, Map<?, ?> sent) {
		Map<String, Integer> now = new HashMap<>(), old = state.friends.get(from.toString());
		for (String g : SOLO) {
			if (!(sent.get(g) instanceof Number n)) continue;
			int v = (int) Math.clamp(n.doubleValue(), 0, 99_999_999);
			if (v <= 0) continue;
			now.put(g, v);
			int mine = best(g), before = old == null ? 0 : old.getOrDefault(g, 0);
			if (old != null && mine > 0 && better(g, v, mine) && (before == 0 || !better(g, before, mine)))
				PhoneUi.note(new PhoneUi.Note("trophy", 0xFFE0A21B, c.name, PhoneUi.tr("beaten", name(g), GamesUi.points(g, v)), PhoneUi.App.RANK, null, "rank:" + g));
		}
		state.friends.put(from.toString(), now);
		save();
	}

	static String name(String game) {
		return PhoneUi.tr("app.game." + game);
	}

	// ---- matches ----

	static Duel board(Match m) {
		if (m.board == null) {
			m.board = Duel.replay(m.game, m.rules, m.moves);
			if (m.board != null) m.moves = m.board.moves;
		}
		return m.board;
	}

	static Match find(String id) {
		for (Match m : state.matches) if (m.id.equals(id)) return m;
		return null;
	}

	static boolean friendly(Match m) {
		return !m.with.isEmpty();
	}

	static UUID friend(Match m) {
		return UUID.fromString(m.with);
	}

	static String opponent(Match m) {
		if (!friendly(m)) return PhoneUi.tr("level." + m.level);
		Store.Contact c = Store.contact(friend(m));
		return c == null ? "?" : c.name;
	}

	static boolean myTurn(Match m) {
		return m.stage == Stage.ACTIVE && board(m).turn() == (m.first ? 0 : 1);
	}

	/** 1 I won, -1 I lost, 0 drawn or never played. */
	static int outcome(Match m) {
		if (m.end.equals("left")) return -1;
		if (m.end.equals("given")) return 1;
		if (m.end.equals("agreed") || m.end.equals("aborted")) return 0;
		// time over: a draw when the other one could never have given mate
		if (m.end.equals("late")) return weak(m, !m.first) ? 0 : -1;
		if (m.end.equals("claimed")) return weak(m, m.first) ? 0 : 1;
		int r = board(m).result();
		return r == Duel.DRAW || r == Duel.ONGOING ? 0 : r == (m.first ? 0 : 1) ? 1 : -1;
	}

	private static boolean weak(Match m, boolean white) {
		return board(m) instanceof Chess c && c.weak(white);
	}

	/** Why the match is over, as the key of a text; empty when there is nothing to add. */
	static String reason(Match m) {
		return switch (m.end) {
			case "left", "given", "agreed" -> m.end;
			case "late", "claimed" -> outcome(m) == 0 ? "weak" : m.end;
			case "" -> board(m) instanceof Chess c ? c.reason : "";
			default -> "";
		};
	}

	/** Milliseconds on a clock now. */
	static long left(Match m, boolean me) {
		long v = me ? m.mine : m.theirs;
		if (m.stage == Stage.ACTIVE && m.since > 0 && me == myTurn(m)) v -= System.currentTimeMillis() - m.since;
		return Math.max(0, v);
	}

	/** The friend's phone knows clocks, draws and the present rules. */
	static boolean modern(UUID friend) {
		Store.Contact c = Store.contact(friend);
		return c != null && c.phone >= 2;
	}

	static boolean canAbort(Match m) {
		return m.rules > 0 && friendly(m) && m.moves.size() < 2;
	}

	/** Matches that wait for me: challenges and moves to make. */
	static int waiting() {
		int n = 0;
		for (Match m : state.matches) if (m.stage == Stage.OFFERED || friendly(m) && myTurn(m)) n++;
		return n;
	}

	static int[] record(String with, String game) {
		return state.record.getOrDefault(with + "/" + game, new int[3]);
	}

	private static Match create(String id, String game, String with, boolean first, Stage stage) {
		Match m = new Match();
		m.id = id;
		m.game = game;
		m.with = with;
		m.first = first;
		m.stage = stage;
		m.time = System.currentTimeMillis();
		state.matches.addFirst(m);
		int over = 0;
		for (Match o : List.copyOf(state.matches)) if (o.stage == Stage.OVER && !o.unsent && ++over > KEEP) state.matches.remove(o);
		return m;
	}

	static Match againstPhone(String game, int level) {
		state.matches.removeIf(m -> !friendly(m) && m.game.equals(game));
		Match m = create(UUID.randomUUID().toString(), game, "", RANDOM.nextBoolean(), Stage.ACTIVE);
		m.level = level;
		m.rules = 1;
		save();
		return m;
	}

	/** Challenges a contact; null when too many matches are open with them. */
	static Match challenge(UUID friend, String game, Boolean first, int minutes, int add) {
		String with = friend.toString();
		if (state.matches.stream().filter(m -> m.with.equals(with) && m.stage == Stage.ASKED).count() >= MAX_OFFERS) return null;
		Match m = create(UUID.randomUUID().toString(), game, with, first == null ? RANDOM.nextBoolean() : first, Stage.ASKED);
		if (modern(friend)) {
			m.rules = 1;
			clock(m, minutes, add);
		}
		send(m);
		save();
		return m;
	}

	private static void clock(Match m, int minutes, int add) {
		m.minutes = Math.clamp(minutes, 0, 180);
		m.add = Math.clamp(add, 0, 60);
		m.mine = m.theirs = m.minutes * 60_000L;
	}

	static void accept(Match m) {
		if (m.stage != Stage.OFFERED) return;
		m.stage = Stage.ACTIVE;
		m.time = System.currentTimeMillis();
		send(m);
		save();
	}

	/** Refuses, withdraws or gives up, whatever fits. */
	static void leave(Match m) {
		switch (m.stage) {
			case OFFERED -> end(m, "declined");
			case ASKED -> end(m, "cancelled");
			case ACTIVE -> end(m, canAbort(m) ? "aborted" : "left");
			case OVER -> {
				return;
			}
		}
		if (friendly(m)) send(m);
		save();
	}

	static boolean play(Match m, int move) {
		return play(m, move, false);
	}

	private static boolean play(Match m, int move, boolean planned) {
		if (!myTurn(m)) return false;
		long left = left(m, true);
		if (m.since > 0 && left <= 0 || !board(m).play(move)) return false; // the clock has run out: the next tick ends the match
		PhoneUi.notes.removeIf(n -> m.id.equals(n.ref()));
		// a planned move costs a tenth of a second
		if (m.since > 0) m.mine = Math.max(1, planned ? m.mine - 100 : left) + m.add * 1000L;
		if (m.draw == 2) m.draw = 0;
		moved(m);
		if (friendly(m)) send(m);
		save();
		return true;
	}

	private static void moved(Match m) {
		m.time = m.moved = System.currentTimeMillis();
		// each one's first move is free, then the clocks run
		m.since = m.minutes > 0 && m.moves.size() >= 2 ? m.moved : 0;
		boolean check = false, taken = false;
		if (board(m) instanceof Chess c) {
			check = c.checked();
			taken = m.men > c.men();
			m.men = c.men();
		}
		CallClient.play(check ? SoundEvents.NOTE_BLOCK_BIT.value() : taken ? SoundEvents.WOOD_BREAK : SoundEvents.WOOD_PLACE, 1.5F);
		if (board(m).result() != Duel.ONGOING) end(m, "");
		PhoneUi.dirty();
	}

	private static void end(Match m, String how) {
		boolean played = m.stage == Stage.ACTIVE;
		if (played) {
			// the clocks stay as they are now
			long mine = left(m, true), theirs = left(m, false);
			m.mine = mine;
			m.theirs = theirs;
		}
		m.stage = Stage.OVER;
		m.end = how;
		m.time = System.currentTimeMillis();
		if (played && m.since > 0) {
			if (how.equals("late")) m.mine = 0;
			else if (how.equals("claimed")) m.theirs = 0;
		}
		m.since = 0;
		m.draw = 0;
		m.planned.clear();
		PhoneUi.dirty();
		if (!played || how.equals("gone") || how.equals("aborted")) return;
		int o = outcome(m);
		state.record.computeIfAbsent(m.with + "/" + m.game, k -> new int[3])[o > 0 ? 0 : o < 0 ? 1 : 2]++;
		CallClient.play(o > 0 ? SoundEvents.PLAYER_LEVELUP : SoundEvents.AMETHYST_BLOCK_HIT, o > 0 ? 1.4F : 0.6F);
	}

	/** Runs the clocks and plays the planned moves, also while another app is open. */
	static void tick() {
		for (Match m : List.copyOf(state.matches)) {
			if (m.stage != Stage.ACTIVE) continue;
			boolean turn = myTurn(m);
			if (m.since > 0) {
				long gone = System.currentTimeMillis() - m.since;
				// the friend's own phone says when their time is over; it has a little longer, for a slow line
				if (turn ? gone >= m.mine : gone >= m.theirs + (Link.online(friend(m)) ? 3_000 : 60_000)) {
					end(m, turn ? "late" : "claimed");
					send(m);
					save();
					Store.Contact c = Store.contact(friend(m));
					if (c != null) tell(m, c, outcome(m) > 0 ? "duel.won" : outcome(m) < 0 ? "duel.lost" : "duel.drawn");
					continue;
				}
				long left = turn ? m.mine - gone : m.theirs - gone;
				if (GamesUi.watching(m) && (left < 10_000 || left / 1000 != (left + 50) / 1000)) PhoneUi.dirty();
			}
			if (turn && !m.planned.isEmpty() && System.currentTimeMillis() - m.moved > 120 && !play(m, m.planned.removeFirst(), true)) {
				m.planned.clear(); // not possible any more, nor what was to follow
				PhoneUi.dirty();
			}
		}
	}

	/** Offers a draw, or accepts the friend's. */
	static void draw(Match m) {
		if (m.stage != Stage.ACTIVE || m.rules == 0) return;
		if (!friendly(m)) {
			if (m.answering) return;
			if (m.moves.size() - m.drawAt >= 6 && board(m) instanceof Chess c) {
				m.drawAt = m.moves.size();
				m.answering = true;
				List<Integer> moves = List.copyOf(m.moves);
				THINKER.execute(() -> {
					boolean yes = ((Chess) Duel.replay(m.game, m.rules, moves)).wouldDraw(!m.first);
					Minecraft.getInstance().execute(() -> {
						m.answering = false;
						if (yes && m.stage == Stage.ACTIVE) end(m, "agreed");
						else PhoneUi.toast(PhoneUi.tr("draw.refused"));
						save();
					});
				});
			} else {
				PhoneUi.toast(PhoneUi.tr("draw.refused"));
			}
			return;
		}
		if (m.draw == 2) {
			end(m, "agreed");
			send(m);
		} else if (m.draw == 0 && m.moves.size() - m.drawAt >= 2 && Link.online(friend(m))) {
			m.draw = 1;
			m.drawAt = m.moves.size();
			say(friend(m), m.id, "draw", m.game, false, m.moves.size(), List.of());
			PhoneUi.toast(PhoneUi.tr("draw.sent"));
		} else {
			PhoneUi.toast(PhoneUi.tr(m.draw == 1 || Link.online(friend(m)) ? "draw.wait" : "offline"));
		}
		save();
	}

	/** Lets the phone answer in the match on the screen. */
	static void think(Match m) {
		if (thinking || friendly(m) || m.stage != Stage.ACTIVE || myTurn(m)) return;
		thinking = true;
		List<Integer> moves = List.copyOf(m.moves);
		long from = System.currentTimeMillis();
		THINKER.execute(() -> {
			int move = -1;
			try {
				move = Duel.replay(m.game, m.rules, moves).think(m.level, RANDOM);
				Thread.sleep(Math.max(0, 550 - (System.currentTimeMillis() - from)));
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			int found = move;
			Minecraft.getInstance().execute(() -> {
				thinking = false;
				if (m.stage != Stage.ACTIVE || m.moves.size() != moves.size() || !board(m).play(found)) return;
				moved(m);
				save();
			});
		});
	}

	// ---- between two phones ----

	/** What the friend has to know about this match now. */
	private static String event(Match m) {
		return switch (m.stage) {
			case ASKED -> "invite";
			case OFFERED -> "";
			case ACTIVE -> "moves";
			case OVER -> switch (m.end) {
				case "declined" -> "decline";
				case "cancelled" -> "cancel";
				case "left" -> "resign";
				case "agreed" -> "agree";
				case "aborted" -> "abort";
				case "late" -> "late";
				case "claimed" -> "claim";
				default -> "moves";
			};
		};
	}

	private static void send(Match m) {
		String event = event(m);
		if (event.isEmpty() || m.end.equals("gone")) return;
		m.unsent = true;
		say(friend(m), m.id, event, m.game, !m.first, m.moves.size(), m.moves);
	}

	private static void say(UUID to, String id, String event, String game, boolean flag, long time, List<Integer> moves) {
		Friends.Head h = new Friends.Head();
		h.id = id;
		h.text = event;
		h.name = game;
		h.flag = flag;
		h.time = time;
		Match m = find(id);
		if (m != null) {
			h.rules = m.rules;
			h.minutes = m.minutes;
			h.add = m.add;
			h.left = (int) m.mine;
		}
		Friends.match(to, h, moves);
	}

	static void onLink(UUID friend) {
		if (!state.best.isEmpty()) Friends.scores(friend, state.best);
		for (Match m : List.copyOf(state.matches))
			if (m.with.equals(friend.toString()) && (m.unsent || m.stage == Stage.ACTIVE)) send(m);
	}

	static void forget(UUID friend) {
		state.friends.remove(friend.toString());
		state.matches.removeIf(m -> m.with.equals(friend.toString()));
		save();
	}

	static void onEvent(UUID from, Store.Contact c, Friends.Head h, List<Integer> theirs) {
		if (h.id == null || h.id.length() > 40 || h.text == null || h.name == null) return;
		Match m = find(h.id);
		if (m != null && !m.with.equals(from.toString())) return;
		if (h.text.equals("ok")) {
			// the friend has received exactly what this phone still has to say
			if (m != null && h.name.equals(event(m)) && h.time == m.moves.size()) {
				m.unsent = false;
				save();
			}
			return;
		}
		if (m == null) {
			if (h.text.equals("moves")) {
				say(from, h.id, "gone", h.name, false, 0, List.of());
				return;
			}
			if (h.text.equals("gone")) return;
			if (h.text.equals("invite")) {
				if (!isDuel(h.name) || crowded(from)) {
					say(from, h.id, "decline", h.name, false, 0, List.of());
					return;
				}
				m = create(h.id, h.name, from.toString(), h.flag, Stage.OFFERED);
				m.rules = Math.clamp(h.rules, 0, 1);
				if (m.rules > 0) clock(m, h.minutes, h.add);
				tell(m, c, "duel.offer");
			}
		} else {
			switch (h.text) {
				case "invite" -> {
					if (m.stage != Stage.OFFERED) {
						send(m); // my answer was lost
						return;
					}
				}
				case "moves" -> {
					if (!moves(m, c, theirs, h.left)) return;
				}
				case "decline" -> {
					if (m.stage == Stage.ASKED) {
						end(m, "declined");
						m.unsent = false;
						tell(m, c, "duel.declined");
					}
				}
				case "cancel" -> {
					if (m.stage == Stage.OFFERED) {
						state.matches.remove(m);
						Match gone = m;
						PhoneUi.notes.removeIf(n -> gone.id.equals(n.ref()));
					}
				}
				case "resign" -> {
					if (m.stage == Stage.ASKED) m.stage = Stage.ACTIVE;
					if (m.stage == Stage.ACTIVE) {
						end(m, "given");
						m.unsent = false;
						tell(m, c, "duel.given");
					}
				}
				case "draw" -> {
					if (m.stage == Stage.ACTIVE && m.rules > 0 && h.time == m.moves.size()) {
						if (m.draw == 1) { // both have offered it
							end(m, "agreed");
							send(m);
						} else {
							m.draw = 2;
						}
						tell(m, c, m.stage == Stage.OVER ? "duel.drawn" : "duel.draw");
						save();
					}
					return;
				}
				case "agree" -> {
					// only a draw that I have really offered, or that both agreed on
					if (m.stage == Stage.ACTIVE && m.draw != 1) return;
					if (m.stage == Stage.ACTIVE) {
						end(m, "agreed");
						m.unsent = false;
						tell(m, c, "duel.drawn");
					}
				}
				case "abort" -> {
					if (m.end.equals("claimed") && h.time > m.moves.size()) annul(m); // they had played, but the line was down
					else if (m.stage == Stage.ACTIVE && m.moves.size() < 2 || m.stage == Stage.ASKED) {
						end(m, "aborted");
						m.unsent = false;
						tell(m, c, "duel.aborted");
					}
				}
				case "late", "claim" -> {
					if (m.minutes == 0) return;
					if (h.text.equals("claim") && (m.end.equals("claimed") || m.stage == Stage.ACTIVE && !myTurn(m))) {
						// the line was down and each waited for the other: nobody has lost
						annul(m);
						send(m);
					} else if (m.stage == Stage.ACTIVE) {
						// their time is over, or they saw mine run out
						end(m, h.text.equals("late") ? "claimed" : "late");
						m.unsent = false;
						tell(m, c, outcome(m) > 0 ? "duel.won" : outcome(m) < 0 ? "duel.lost" : "duel.drawn");
					}
				}
				case "gone" -> {
					if (m.stage == Stage.ACTIVE || m.stage == Stage.ASKED) end(m, "gone");
					m.unsent = false;
				}
				default -> {
					return;
				}
			}
		}
		save();
		if (!h.text.equals("gone")) say(from, h.id, "ok", h.text, false, h.time, List.of());
	}

	private static boolean crowded(UUID from) {
		int offers = 0, running = 0;
		for (Match m : state.matches) {
			if (!m.with.equals(from.toString())) continue;
			if (m.stage == Stage.OFFERED) offers++;
			if (m.stage != Stage.OVER) running++;
		}
		return offers >= MAX_OFFERS || running >= MAX_RUNNING;
	}

	private static void annul(Match m) {
		int[] r = state.record.get(m.with + "/" + m.game);
		if (m.end.equals("claimed") && r != null) r[outcome(m) > 0 ? 0 : 2]--;
		end(m, "aborted");
	}

	/** The friend's list of moves; true when it is understood and can be confirmed. */
	private static boolean moves(Match m, Store.Contact c, List<Integer> theirs, int left) {
		if (m.stage == Stage.OFFERED) return false;
		if (m.stage == Stage.ASKED) {
			m.stage = Stage.ACTIVE;
			m.unsent = false;
			m.time = System.currentTimeMillis();
			if (theirs.isEmpty()) tell(m, c, "duel.accepted");
		}
		int mine = m.moves.size();
		if (theirs.size() < mine || List.of("left", "late", "claimed", "agreed", "aborted").contains(m.end)) {
			send(m); // they miss my last move, or how it ended
			return false;
		}
		if (!theirs.subList(0, mine).equals(m.moves)) return false;
		if (theirs.size() == mine) return true;
		// only one move at a time can be new, only on their turn, and only a legal one
		if (theirs.size() != mine + 1 || m.stage != Stage.ACTIVE || myTurn(m) || !board(m).play(theirs.getLast())) return false;
		m.unsent = false;
		if (m.since > 0) m.theirs = Math.clamp(left, 1, m.theirs + m.add * 1000L);
		if (m.draw == 1) m.draw = 0; // whoever plays on does not want the draw
		moved(m);
		tell(m, c, m.stage == Stage.ACTIVE ? "duel.turn" : outcome(m) > 0 ? "duel.won" : outcome(m) < 0 ? "duel.lost" : "duel.drawn");
		return true;
	}

	/** As everybody writes it: 10 min, or 15|10 with seconds for each move. */
	static String speed(int minutes, int add) {
		return minutes == 0 ? PhoneUi.tr("no_clock") : add == 0 ? minutes + " min" : minutes + "|" + add;
	}

	private static void tell(Match m, Store.Contact c, String key) {
		if (GamesUi.watching(m)) {
			PhoneUi.dirty();
			return;
		}
		PhoneUi.note(new PhoneUi.Note(m.game, GamesUi.color(m.game), c.name, PhoneUi.tr(key, name(m.game) + (key.equals("duel.offer") && m.minutes > 0 ? " (" + speed(m.minutes, m.add) + ")" : "")), PhoneUi.App.BOARD, null, m.id));
		CallClient.play(key.equals("duel.offer") ? SoundEvents.EXPERIENCE_ORB_PICKUP : SoundEvents.SCULK_CLICKING, 1.2F);
	}
}
