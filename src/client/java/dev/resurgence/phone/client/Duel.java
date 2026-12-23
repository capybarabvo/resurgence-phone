package dev.resurgence.phone.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** A two player board game. A match is only its list of moves, so both phones can check every one of them. */
abstract class Duel {
	static final int ONGOING = -1, FIRST = 0, SECOND = 1, DRAW = 2;

	final List<Integer> moves = new ArrayList<>();

	/** Rules 0 are those of the first version, still played with a phone that has not been updated. */
	static Duel create(String game, int rules) {
		return switch (game) {
			case "chess" -> new Chess(rules > 0);
			case "four" -> new Four();
			default -> new Tris();
		};
	}

	/** Replays a whole match; null when one of the moves is not allowed. */
	static Duel replay(String game, int rules, List<Integer> moves) {
		Duel d = create(game, rules);
		for (Integer m : moves) if (m == null || !d.play(m)) return null;
		return d;
	}

	/** 0 when the player who began has to move, 1 for the other. */
	final int turn() {
		return moves.size() & 1;
	}

	final boolean play(int move) {
		if (result() != ONGOING || !legal(move)) return false;
		apply(move);
		moves.add(move);
		return true;
	}

	abstract int result();

	abstract boolean legal(int move);

	protected abstract void apply(int move);

	/** A move for the phone; level goes from 0 to 2. */
	abstract int think(int level, Random random);

	// ---- tic tac toe ----

	static final class Tris extends Duel {
		static final int[][] LINES = {{0, 1, 2}, {3, 4, 5}, {6, 7, 8}, {0, 3, 6}, {1, 4, 7}, {2, 5, 8}, {0, 4, 8}, {2, 4, 6}};
		/** 0 empty, 1 first player, 2 second player. */
		final int[] cells = new int[9];

		int[] line() {
			for (int[] l : LINES) if (cells[l[0]] != 0 && cells[l[0]] == cells[l[1]] && cells[l[1]] == cells[l[2]]) return l;
			return null;
		}

		@Override
		int result() {
			int[] l = line();
			return l != null ? cells[l[0]] - 1 : moves.size() == 9 ? DRAW : ONGOING;
		}

		@Override
		boolean legal(int m) {
			return m >= 0 && m < 9 && cells[m] == 0;
		}

		@Override
		protected void apply(int m) {
			cells[m] = turn() + 1;
		}

		@Override
		int think(int level, Random random) {
			List<Integer> free = new ArrayList<>(), best = new ArrayList<>();
			int top = -100, me = turn() + 1;
			for (int m = 0; m < 9; m++) {
				if (cells[m] != 0) continue;
				free.add(m);
				cells[m] = me;
				int v = -value(3 - me, moves.size() + 1);
				cells[m] = 0;
				if (v > top) best.clear();
				if (v >= top) best.add(m);
				top = Math.max(top, v);
			}
			List<Integer> from = level == 0 || level == 1 && random.nextInt(4) == 0 ? free : best;
			return from.get(random.nextInt(from.size()));
		}

		private int value(int me, int played) {
			if (line() != null) return played - 10; // the other one has just won
			if (played == 9) return 0;
			int top = -100;
			for (int m = 0; m < 9; m++) {
				if (cells[m] != 0) continue;
				cells[m] = me;
				top = Math.max(top, -value(3 - me, played + 1));
				cells[m] = 0;
			}
			return top;
		}
	}

	// ---- four in a row ----

	static final class Four extends Duel {
		static final int COLS = 7, ROWS = 6;
		/** Column + row * 7, row 0 at the bottom. */
		final int[] cells = new int[COLS * ROWS];
		private int winner;

		int height(int col) {
			int r = 0;
			while (r < ROWS && cells[col + r * COLS] != 0) r++;
			return r;
		}

		@Override
		int result() {
			return winner > 0 ? winner - 1 : moves.size() == COLS * ROWS ? DRAW : ONGOING;
		}

		@Override
		boolean legal(int col) {
			return col >= 0 && col < COLS && cells[col + (ROWS - 1) * COLS] == 0;
		}

		@Override
		protected void apply(int col) {
			int row = height(col), me = turn() + 1;
			cells[col + row * COLS] = me;
			if (line(col, row) != null) winner = me;
		}

		/** The winning cells through this one, or null. */
		int[] line(int col, int row) {
			int me = cells[col + row * COLS];
			if (me == 0) return null;
			for (int[] d : new int[][] {{1, 0}, {0, 1}, {1, 1}, {1, -1}}) {
				int from = 0, to = 0;
				while (at(col - d[0] * (from + 1), row - d[1] * (from + 1)) == me) from++;
				while (at(col + d[0] * (to + 1), row + d[1] * (to + 1)) == me) to++;
				if (from + to < 3) continue;
				int[] out = new int[from + to + 1];
				for (int i = -from; i <= to; i++) out[i + from] = col + d[0] * i + (row + d[1] * i) * COLS;
				return out;
			}
			return null;
		}

		private int at(int c, int r) {
			return c < 0 || c >= COLS || r < 0 || r >= ROWS ? -1 : cells[c + r * COLS];
		}

		@Override
		int think(int level, Random random) {
			int depth = level == 0 ? 1 : level == 1 ? 3 : 7, me = turn() + 1, top = -1_000_000;
			List<Integer> best = new ArrayList<>();
			for (int c : ORDER) {
				if (!legal(c)) continue;
				int r = height(c);
				cells[c + r * COLS] = me;
				int v = line(c, r) != null ? 100_000 : -search(3 - me, depth - 1, moves.size() + 1, -1_000_000, -top + 1);
				cells[c + r * COLS] = 0;
				if (v > top) best.clear();
				if (v >= top) best.add(c);
				top = Math.max(top, v);
			}
			return best.get(random.nextInt(best.size()));
		}

		private static final int[] ORDER = {3, 2, 4, 1, 5, 0, 6};

		private int search(int me, int depth, int played, int alpha, int beta) {
			if (played == COLS * ROWS) return 0;
			if (depth <= 0) return score(me) - score(3 - me);
			for (int c : ORDER) {
				if (!legal(c)) continue;
				int r = height(c);
				cells[c + r * COLS] = me;
				int v = line(c, r) != null ? 100_000 - played : -search(3 - me, depth - 1, played + 1, -beta, -alpha);
				cells[c + r * COLS] = 0;
				alpha = Math.max(alpha, v);
				if (alpha >= beta) break;
			}
			return alpha;
		}

		/** Counts the groups of four that this player can still fill. */
		private int score(int who) {
			int sum = 0;
			for (int c = 0; c < COLS; c++) {
				for (int r = 0; r < ROWS; r++) {
					for (int k = 0; k < 4; k++) {
						int dx = k == 1 ? 0 : 1, dy = k == 0 ? 0 : k == 3 ? -1 : 1, n = 0;
						for (int i = 0; i < 4 && n >= 0; i++) {
							int v = at(c + dx * i, r + dy * i);
							n = v == who ? n + 1 : v == 0 ? n : -1;
						}
						if (n > 0) sum += n * n * n;
					}
				}
			}
			return sum;
		}
	}
}
