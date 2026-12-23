package dev.resurgence.phone.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** The complete rules of chess. Square 0 is a1, 63 is h8. A move is from | to << 6 | promotion << 12. */
final class Chess extends Duel {
	static final int PAWN = 1, KNIGHT = 2, BISHOP = 3, ROOK = 4, QUEEN = 5, KING = 6;
	private static final int[] BACK = {ROOK, KNIGHT, BISHOP, QUEEN, KING, BISHOP, KNIGHT, ROOK};
	private static final int[][] KNIGHTS = {{1, 2}, {2, 1}, {2, -1}, {1, -2}, {-1, -2}, {-2, -1}, {-2, 1}, {-1, 2}};
	private static final int[][] AROUND = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

	/** Positive for white, negative for black. */
	int[] board = new int[64];
	/** Castling still possible: 1 white short, 2 white long, 4 black short, 8 black long. */
	private int castling = 15;
	private int passing = -1, quiet;
	private boolean white = true;
	private Map<String, Integer> seen = new HashMap<>();
	private int result = ONGOING;
	/** Why the game is over: mate, stalemate, repetition, fifty, material; empty while it goes on. */
	String reason = "";
	/** The draws of the great chess sites; false for a match with a phone that still has the first version of the rules. */
	private boolean modern = true;
	private List<Integer> legal;

	Chess(boolean modern) {
		this();
		this.modern = modern;
	}

	Chess() {
		for (int i = 0; i < 8; i++) {
			board[i] = BACK[i];
			board[8 + i] = PAWN;
			board[48 + i] = -PAWN;
			board[56 + i] = -BACK[i];
		}
		legal = generate();
		seen.put(key(), 1);
	}

	/** Position in the usual FEN notation, for the tests. */
	Chess(String fen) {
		String[] p = fen.split(" ");
		int sq = 56;
		for (char c : p[0].toCharArray()) {
			if (c == '/') sq -= 16;
			else if (Character.isDigit(c)) sq += c - '0';
			else board[sq++] = " PNBRQK".indexOf(Character.toUpperCase(c)) * (Character.isUpperCase(c) ? 1 : -1);
		}
		white = p[1].equals("w");
		castling = (p[2].contains("K") ? 1 : 0) | (p[2].contains("Q") ? 2 : 0) | (p[2].contains("k") ? 4 : 0) | (p[2].contains("q") ? 8 : 0);
		passing = p[3].equals("-") ? -1 : p[3].charAt(0) - 'a' + (p[3].charAt(1) - '1') * 8;
		if (p.length > 4) quiet = Integer.parseInt(p[4]);
		legal = generate();
		settle();
	}

	/** How many pieces are on the board. */
	int men() {
		int n = 0;
		for (int p : board) if (p != 0) n++;
		return n;
	}

	@Override
	int result() {
		return result;
	}

	@Override
	boolean legal(int move) {
		return legal.contains(move);
	}

	/** The squares this piece may go to, as moves. */
	List<Integer> from(int square) {
		return legal.stream().filter(m -> (m & 63) == square).toList();
	}

	@Override
	protected void apply(int move) {
		make(move);
		seen.merge(key(), 1, Integer::sum);
		legal = generate();
		settle();
	}

	private void settle() {
		reason = legal.isEmpty() ? checked() ? "mate" : "stalemate" : bare() ? "material" : seen.getOrDefault(key(), 0) >= 3 ? "repetition" : quiet >= 100 ? "fifty" : "";
		if (reason.equals("mate")) result = white ? SECOND : FIRST;
		else if (!reason.isEmpty()) result = DRAW;
	}

	/** This side cannot give mate by itself: a lone king, one minor piece, or two knights against a lone king. */
	boolean weak(boolean ofWhite) {
		int knights = 0, bishops = 0, others = 0;
		for (int p : board) {
			int mine = ofWhite ? p : -p;
			if (mine == PAWN || mine == ROOK || mine == QUEEN) return false;
			if (mine == KNIGHT) knights++;
			if (mine == BISHOP) bishops++;
			if (mine < 0 && mine != -KING) others++;
		}
		return knights + bishops <= 1 || bishops == 0 && knights == 2 && others == 0;
	}

	/** Neither side has enough pieces to win. */
	private boolean bare() {
		if (modern && weak(true) && weak(false)) return true;
		int minor = 0, shade = -1;
		boolean oneShade = true, knights = false;
		for (int i = 0; i < 64; i++) {
			int p = Math.abs(board[i]);
			if (p == PAWN || p == ROOK || p == QUEEN) return false;
			if (p == KNIGHT || p == BISHOP) minor++;
			if (p == KNIGHT) knights = true;
			if (p == BISHOP) {
				int s = (i ^ i >> 3) & 1;
				if (shade >= 0 && shade != s) oneShade = false;
				shade = s;
			}
		}
		return minor <= 1 || !knights && oneShade;
	}

	private String key() {
		// a pawn that cannot really be taken in passing does not make a new position
		boolean real = passing >= 0 && legal != null && generatePassing();
		return Arrays.toString(board) + white + castling + (real ? passing : -1);
	}

	private boolean generatePassing() {
		for (int m : generate()) if ((m >> 6 & 63) == passing && Math.abs(board[m & 63]) == PAWN && (m & 7) != (passing & 7)) return true;
		return false;
	}

	boolean checked() {
		return attacked(king(white), !white);
	}

	int king(boolean ofWhite) {
		for (int i = 0; i < 64; i++) if (board[i] == (ofWhite ? KING : -KING)) return i;
		return -1;
	}

	private boolean attacked(int sq, boolean byWhite) {
		if (sq < 0) return true;
		int s = byWhite ? 1 : -1, x = sq & 7, y = sq >> 3;
		for (int dx = -1; dx <= 1; dx += 2) if (at(x + dx, y - s) == s * PAWN) return true;
		for (int[] d : KNIGHTS) if (at(x + d[0], y + d[1]) == s * KNIGHT) return true;
		for (int k = 0; k < 8; k++) {
			int[] d = AROUND[k];
			for (int i = 1; i < 8; i++) {
				int p = at(x + d[0] * i, y + d[1] * i);
				if (p == 0) continue;
				if (p == 99) break;
				p *= s;
				if (p == QUEEN || p == (k < 4 ? ROOK : BISHOP) || i == 1 && p == KING) return true;
				break;
			}
		}
		return false;
	}

	/** 99 outside the board. */
	private int at(int x, int y) {
		return x < 0 || x > 7 || y < 0 || y > 7 ? 99 : board[x + y * 8];
	}

	List<Integer> generate() {
		List<Integer> all = new ArrayList<>(48), out = new ArrayList<>(48);
		int s = white ? 1 : -1;
		for (int sq = 0; sq < 64; sq++) {
			int p = board[sq] * s, x = sq & 7, y = sq >> 3;
			if (p <= 0) continue;
			if (p == PAWN) {
				if (at(x, y + s) == 0) {
					pawn(all, sq, sq + 8 * s);
					if (y == (white ? 1 : 6) && at(x, y + 2 * s) == 0) all.add(sq | sq + 16 * s << 6);
				}
				for (int dx = -1; dx <= 1; dx += 2) {
					int t = at(x + dx, y + s), to = sq + 8 * s + dx;
					if (t != 99 && (t * s < 0 || to == passing)) pawn(all, sq, to);
				}
			} else if (p == KNIGHT || p == KING) {
				for (int[] d : p == KNIGHT ? KNIGHTS : AROUND) {
					int t = at(x + d[0], y + d[1]);
					if (t != 99 && t * s <= 0) all.add(sq | x + d[0] + (y + d[1]) * 8 << 6);
				}
				if (p == KING) castle(all, sq);
			} else {
				for (int k = p == BISHOP ? 4 : 0; k < (p == ROOK ? 4 : 8); k++) {
					for (int i = 1; i < 8; i++) {
						int nx = x + AROUND[k][0] * i, ny = y + AROUND[k][1] * i, t = at(nx, ny);
						if (t == 99 || t * s > 0) break;
						all.add(sq | nx + ny * 8 << 6);
						if (t != 0) break;
					}
				}
			}
		}
		for (int m : all) {
			Undo u = make(m);
			if (!attacked(king(!white), white)) out.add(m);
			undo(u);
		}
		return out;
	}

	private void pawn(List<Integer> all, int from, int to) {
		if (to >= 56 || to < 8) for (int p = QUEEN; p >= KNIGHT; p--) all.add(from | to << 6 | p << 12);
		else all.add(from | to << 6);
	}

	private void castle(List<Integer> all, int sq) {
		int home = white ? 4 : 60, rights = white ? castling : castling >> 2;
		if (sq != home || (rights & 3) == 0 || attacked(sq, !white)) return;
		if ((rights & 1) != 0 && board[sq + 1] == 0 && board[sq + 2] == 0 && !attacked(sq + 1, !white)) all.add(sq | sq + 2 << 6);
		if ((rights & 2) != 0 && board[sq - 1] == 0 && board[sq - 2] == 0 && board[sq - 3] == 0 && !attacked(sq - 1, !white)) all.add(sq | sq - 2 << 6);
	}

	private record Undo(int[] board, int castling, int passing, int quiet) {}

	private Undo make(int m) {
		Undo u = new Undo(board, castling, passing, quiet);
		board = board.clone();
		int from = m & 63, to = m >> 6 & 63, p = board[from], kind = Math.abs(p), s = white ? 1 : -1;
		quiet = kind == PAWN || board[to] != 0 ? 0 : quiet + 1;
		if (kind == PAWN && to == passing) board[to - 8 * s] = 0;
		board[to] = m >> 12 > 0 ? (m >> 12) * s : p;
		board[from] = 0;
		if (kind == KING && Math.abs(to - from) == 2) {
			int rook = to > from ? to + 1 : to - 2, next = to > from ? to - 1 : to + 1;
			board[next] = board[rook];
			board[rook] = 0;
		}
		passing = kind == PAWN && Math.abs(to - from) == 16 ? (from + to) / 2 : -1;
		for (int sq : new int[] {from, to}) {
			castling &= switch (sq) {
				case 4 -> ~3;
				case 60 -> ~12;
				case 7 -> ~1;
				case 0 -> ~2;
				case 63 -> ~4;
				case 56 -> ~8;
				default -> ~0;
			};
		}
		white = !white;
		return u;
	}

	private void undo(Undo u) {
		board = u.board;
		castling = u.castling;
		passing = u.passing;
		quiet = u.quiet;
		white = !white;
	}

	/** Counts the positions after this many moves; compared with the known numbers in the tests. */
	long count(int depth) {
		if (depth == 0) return 1;
		long n = 0;
		for (int m : generate()) {
			Undo u = make(m);
			n += count(depth - 1);
			undo(u);
		}
		return n;
	}

	// ---- for the player ----

	/** The king may castle with the rook on this square: the move, or -1. */
	int castleWith(int from, int rook) {
		if (Math.abs(board[from]) != KING || from >> 3 != rook >> 3 || board[rook] != Integer.signum(board[from]) * ROOK) return -1;
		int move = from | from + (rook > from ? 2 : -2) << 6;
		return legal.contains(move) ? move : -1;
	}

	/** The pieces after moves that are only planned, whatever the friend plays. */
	int[] planned(List<Integer> plan) {
		int[] b = board.clone();
		for (int m : plan) {
			int from = m & 63, to = m >> 6 & 63, p = b[from], s = Integer.signum(p);
			b[to] = m >> 12 > 0 ? (m >> 12) * s : p;
			b[from] = 0;
			if (Math.abs(p) == KING && Math.abs(to - from) == 2) {
				int rook = to > from ? to + 1 : to - 2;
				if (rook >= 0 && rook < 64 && b[rook] == s * ROOK) {
					b[to > from ? to - 1 : to + 1] = b[rook];
					b[rook] = 0;
				}
			}
		}
		return b;
	}

	/** Where a piece could go on an empty board: what is in the way now may be gone when the move is played. */
	List<Integer> reach(int[] b, int sq) {
		List<Integer> out = new ArrayList<>();
		int p = Math.abs(b[sq]), s = Integer.signum(b[sq]), x = sq & 7, y = sq >> 3;
		for (int to = 0; to < 64; to++) {
			int dx = (to & 7) - x, dy = (to >> 3) - y, ax = Math.abs(dx), ay = Math.abs(dy);
			if (to == sq) continue;
			boolean line = dx == 0 || dy == 0, slope = ax == ay;
			if (switch (p) {
				case PAWN -> dy == s && ax <= 1 || dx == 0 && dy == 2 * s && y == (s > 0 ? 1 : 6);
				case KNIGHT -> ax * ay == 2;
				case BISHOP -> slope;
				case ROOK -> line;
				case QUEEN -> line || slope;
				case KING -> Math.max(ax, ay) == 1 || dy == 0 && ax == 2 && sq == (s > 0 ? 4 : 60) && (castling & (dx > 0 ? 1 : 2) << (s > 0 ? 0 : 2)) != 0;
				default -> false;
			}) out.add(to);
		}
		return out;
	}

	/** This move in the usual notation; the letters are those of knight, bishop, rook, queen and king. */
	private String notation(int m, String letters) {
		int from = m & 63, to = m >> 6 & 63, kind = Math.abs(board[from]);
		String s;
		if (kind == KING && Math.abs(to - from) == 2) {
			s = to > from ? "O-O" : "O-O-O";
		} else {
			boolean takes = board[to] != 0 || kind == PAWN && (from & 7) != (to & 7);
			StringBuilder b = new StringBuilder();
			if (kind == PAWN) {
				if (takes) b.append((char) ('a' + (from & 7)));
			} else {
				b.append(letters.charAt(kind - KNIGHT));
				boolean twin = false, file = false, rank = false;
				for (int o : legal) {
					int of = o & 63;
					if (of == from || (o >> 6 & 63) != to || Math.abs(board[of]) != kind) continue;
					twin = true;
					file |= (of & 7) == (from & 7);
					rank |= of >> 3 == from >> 3;
				}
				if (twin && (!file || rank)) b.append((char) ('a' + (from & 7)));
				if (file) b.append((char) ('1' + (from >> 3)));
			}
			if (takes) b.append('x');
			b.append((char) ('a' + (to & 7))).append((char) ('1' + (to >> 3)));
			if (m >> 12 > 0) b.append('=').append(letters.charAt((m >> 12) - KNIGHT));
			s = b.toString();
		}
		return s;
	}

	/** The whole match in the usual notation. */
	static List<String> notation(List<Integer> moves, String letters) {
		List<String> out = new ArrayList<>();
		Chess c = new Chess(false);
		for (int m : moves) {
			String s = c.notation(m, letters);
			c.make(m);
			c.legal = c.generate();
			out.add(s + (c.checked() ? c.legal.isEmpty() ? "#" : "+" : ""));
		}
		return out;
	}

	// ---- the phone as an opponent ----

	/** The phone accepts a draw when it does not stand better, and not at the very beginning. */
	boolean wouldDraw(boolean phoneIsWhite) {
		if (moves.size() < 20) return false;
		int v = search(2, -1_000_000, 1_000_000);
		return (white == phoneIsWhite ? v : -v) <= 0;
	}


	private static final int[] WORTH = {0, 100, 320, 330, 500, 900, 0};

	@Override
	int think(int level, Random random) {
		int top = -1_000_000, best = legal.getFirst(), depth = level + 1;
		List<Integer> all = ordered(legal);
		for (int m : all) {
			Undo u = make(m);
			int v = -search(depth - 1, -1_000_000, -top + 40);
			if (seen.getOrDefault(key(), 0) >= 2) v = Math.min(v, 0);
			undo(u);
			v += random.nextInt(level == 0 ? 90 : 12); // not always the same game
			if (v > top) {
				top = v;
				best = m;
			}
		}
		return best;
	}

	private List<Integer> ordered(List<Integer> moves) {
		List<Integer> out = new ArrayList<>(moves);
		out.sort((a, b) -> gain(b) - gain(a));
		return out;
	}

	private int gain(int m) {
		int taken = Math.abs(board[m >> 6 & 63]);
		return (taken == 0 ? 0 : WORTH[taken] * 10 - WORTH[Math.abs(board[m & 63])] + 1000) + WORTH[m >> 12];
	}

	private int search(int depth, int alpha, int beta) {
		List<Integer> moves = generate();
		if (moves.isEmpty()) return checked() ? -100_000 - depth : 0;
		if (quiet >= 100) return 0;
		if (depth <= 0) {
			// go on with captures only, so a piece is not given away at the edge of the search
			int stand = score();
			if (stand >= beta || depth <= -4) return stand;
			alpha = Math.max(alpha, stand);
			moves.removeIf(m -> board[m >> 6 & 63] == 0);
		}
		for (int m : ordered(moves)) {
			Undo u = make(m);
			int v = -search(depth - 1, -beta, -alpha);
			undo(u);
			alpha = Math.max(alpha, v);
			if (alpha >= beta) break;
		}
		return alpha;
	}

	private int score() {
		int sum = 0, heavy = 0;
		for (int p : board) if (Math.abs(p) > PAWN && Math.abs(p) < KING) heavy += WORTH[Math.abs(p)];
		for (int i = 0; i < 64; i++) {
			int p = board[i], kind = Math.abs(p);
			if (p == 0) continue;
			int x = i & 7, y = p > 0 ? i >> 3 : 7 - (i >> 3);
			int centre = 6 - Math.max(Math.abs(2 * x - 7), Math.abs(2 * (i >> 3) - 7));
			int v = WORTH[kind] + switch (kind) {
				case PAWN -> y * y * 2 + (x > 1 && x < 6 ? centre * 3 : 0);
				case KNIGHT -> centre * 8 - (y == 0 ? 10 : 0);
				case BISHOP -> centre * 4 - (y == 0 ? 10 : 0);
				case ROOK -> y == 6 ? 20 : 0;
				case QUEEN -> centre;
				default -> heavy > 2600 ? (y == 0 && (x == 6 || x == 2) ? 35 : 0) - y * 20 : centre * 6;
			};
			sum += p > 0 ? v : -v;
		}
		return white ? sum : -sum;
	}
}
