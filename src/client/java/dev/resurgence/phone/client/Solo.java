package dev.resurgence.phone.client;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Random;

/** The rules of the games played for points. No drawing and no Minecraft in here. */
final class Solo {
	private Solo() {}

	// ---- blocks on an 8x8 field ----

	static final class Blocks {
		static final int SIZE = 8;
		private static final String[] SHAPES = {"#", "##", "#/#", "###", "#/#/#", "####", "#/#/#/#", "#####", "#/#/#/#/#", "##/##", "###/###", "##/##/##", "###/###/###",
				"#./##", ".#/##", "##/#.", "##/.#", "#../#../###", "..#/..#/###", "###/#../#..", "###/..#/..#", "#./#./##", ".#/.#/##", "##/#./#.", "##/.#/.#",
				"###/#..", "###/..#", "#../###", "..#/###", ".#./###", "###/.#.", "#./##/#.", ".#/##/.#", ".##/##.", "##./.##", "#./##/.#", ".#/##/#."};

		/** Filled cells as x + y * 100. */
		record Piece(List<int[]> cells, int w, int h, int color) {}

		final int[][] field = new int[SIZE][SIZE];
		final Piece[] tray = new Piece[3];
		int score, combo, lastLines;
		/** The last piece has left the field empty. */
		boolean cleared;
		private int idle;
		boolean over;
		private final Random random;

		Blocks(Random random) {
			this.random = random;
			deal();
		}

		private Piece piece(int shape) {
			String[] rows = SHAPES[shape].split("/");
			List<int[]> cells = new ArrayList<>();
			for (int y = 0; y < rows.length; y++) for (int x = 0; x < rows[y].length(); x++) if (rows[y].charAt(x) == '#') cells.add(new int[] {x, y});
			return new Piece(cells, rows[0].length(), rows.length, 1 + random.nextInt(6));
		}

		/** Three new pieces; at least one has a place. */
		private void deal() {
			for (int tries = 0; tries < 60; tries++) {
				for (int i = 0; i < 3; i++) tray[i] = piece(random.nextInt(SHAPES.length));
				if (canPlay()) return;
			}
			tray[random.nextInt(3)] = piece(0);
		}

		boolean fits(Piece p, int x, int y) {
			for (int[] c : p.cells) {
				int cx = x + c[0], cy = y + c[1];
				if (cx < 0 || cy < 0 || cx >= SIZE || cy >= SIZE || field[cy][cx] != 0) return false;
			}
			return true;
		}

		private boolean canPlay() {
			for (Piece p : tray) if (p != null) for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) if (fits(p, x, y)) return true;
			return false;
		}

		/** Rows (0-7) and columns (8-15) that would be full with this piece here. */
		List<Integer> full(Piece p, int x, int y) {
			boolean[][] on = new boolean[SIZE][SIZE];
			for (int r = 0; r < SIZE; r++) for (int c = 0; c < SIZE; c++) on[r][c] = field[r][c] != 0;
			if (p != null) for (int[] c : p.cells) on[y + c[1]][x + c[0]] = true;
			List<Integer> out = new ArrayList<>();
			for (int i = 0; i < SIZE; i++) {
				boolean row = true, col = true;
				for (int k = 0; k < SIZE; k++) {
					row &= on[i][k];
					col &= on[k][i];
				}
				if (row) out.add(i);
				if (col) out.add(8 + i);
			}
			return out;
		}

		boolean place(int slot, int x, int y) {
			Piece p = tray[slot];
			if (over || p == null || !fits(p, x, y)) return false;
			for (int[] c : p.cells) field[y + c[1]][x + c[0]] = p.color;
			tray[slot] = null;
			List<Integer> lines = full(null, 0, 0);
			for (int l : lines) for (int k = 0; k < SIZE; k++) if (l < 8) field[l][k] = 0; else field[k][l - 8] = 0;
			lastLines = lines.size();
			// a combo goes on as long as a line is completed within three pieces
			if (!lines.isEmpty()) {
				combo++;
				idle = 0;
			} else if (++idle >= 3) {
				combo = 0;
			}
			score += p.cells.size() + 10 * lines.size() * (lines.size() + 1) / 2 * Math.max(1, combo);
			cleared = !lines.isEmpty() && Arrays.stream(field).allMatch(row -> Arrays.stream(row).allMatch(v -> v == 0));
			if (cleared) score += 300;
			if (tray[0] == null && tray[1] == null && tray[2] == null) deal();
			over = !canPlay();
			return true;
		}
	}

	// ---- snake ----

	static final class Snake {
		static final int W = 16, H = 17;
		final Deque<int[]> body = new ArrayDeque<>();
		int[] food;
		int dx = 1, dy, score;
		boolean over;
		private final Deque<int[]> turns = new ArrayDeque<>();
		private final Random random;

		Snake(Random random) {
			this.random = random;
			for (int i = 0; i < 4; i++) body.addFirst(new int[] {3 + i, H / 2});
			feed();
		}

		private void feed() {
			List<int[]> free = new ArrayList<>();
			for (int x = 0; x < W; x++) for (int y = 0; y < H; y++) if (!on(x, y)) free.add(new int[] {x, y});
			if (free.isEmpty()) over = true;
			else food = free.get(random.nextInt(free.size()));
		}

		boolean on(int x, int y) {
			for (int[] c : body) if (c[0] == x && c[1] == y) return true;
			return false;
		}

		/** Keeps up to two turns, so two quick keys both count. */
		void turn(int x, int y) {
			int[] last = turns.isEmpty() ? new int[] {dx, dy} : turns.peekLast();
			if (turns.size() < 2 && (last[0] != x || last[1] != y) && (last[0] != -x || last[1] != -y)) turns.add(new int[] {x, y});
		}

		/** Milliseconds between two steps, the same for the whole game. */
		int pace() {
			return 125;
		}

		void step() {
			if (over) return;
			if (!turns.isEmpty()) {
				int[] t = turns.poll();
				dx = t[0];
				dy = t[1];
			}
			int x = body.peekFirst()[0] + dx, y = body.peekFirst()[1] + dy;
			boolean eats = x == food[0] && y == food[1];
			int[] tail = eats ? null : body.pollLast();
			if (x < 0 || y < 0 || x >= W || y >= H || on(x, y)) {
				if (tail != null) body.addLast(tail);
				over = true;
				return;
			}
			body.addFirst(new int[] {x, y});
			if (eats) {
				score++;
				feed();
			}
		}
	}

	// ---- falling pieces ----

	/** The rules of the modern game: seven piece bag, rotation with the official wall kicks, half a second before a piece locks. */
	static final class Tetro {
		static final int W = 10, H = 20;
		private static final int HIDDEN = 20, LOCK = 500, MOVES = 15;
		/** Four rotations of each piece as cells in a 4x4 box, in the order I O T S Z J L. */
		private static final int[][] BASE = {{0, 1, 1, 1, 2, 1, 3, 1}, {1, 0, 2, 0, 1, 1, 2, 1}, {1, 0, 0, 1, 1, 1, 2, 1}, {1, 0, 2, 0, 0, 1, 1, 1}, {0, 0, 1, 0, 1, 1, 2, 1}, {0, 0, 0, 1, 1, 1, 2, 1}, {2, 0, 0, 1, 1, 1, 2, 1}};
		/** Wall kicks from each direction clockwise to the next: x to the right, y upwards. The way back is the opposite. */
		private static final int[][][] KICKS = {
				{{0, 0}, {-1, 0}, {-1, 1}, {0, -2}, {-1, -2}}, {{0, 0}, {1, 0}, {1, -1}, {0, 2}, {1, 2}},
				{{0, 0}, {1, 0}, {1, 1}, {0, -2}, {1, -2}}, {{0, 0}, {-1, 0}, {-1, -1}, {0, 2}, {-1, 2}}};
		private static final int[][][] KICKS_I = {
				{{0, 0}, {-2, 0}, {1, 0}, {-2, -1}, {1, 2}}, {{0, 0}, {-1, 0}, {2, 0}, {-1, 2}, {2, -1}},
				{{0, 0}, {2, 0}, {-1, 0}, {2, 1}, {-1, -2}}, {{0, 0}, {1, 0}, {-2, 0}, {1, -2}, {-2, 1}}};
		/** With twenty rows above the ones that are seen. */
		private final int[][] field = new int[HIDDEN + H][W];
		int kind, turn, x, y, held = -1, score, lines;
		/** Completed rows in a row, -1 without; and whether the last ones were a four or a T-spin. */
		int combo = -1;
		boolean chain;
		/** What the last piece did: single, double, triple, four, spin, spin1, spin2, spin3, mini, clear; and its points. */
		String feat = "";
		int gained;
		boolean over, swapped;
		private double fall, lock;
		private int resets, lowest, kick = -1;
		private final List<Integer> bag = new ArrayList<>();
		private final Random random;

		Tetro(Random random) {
			this.random = random;
			spawn(draw());
		}

		/** What is in a cell; rows above the field are negative. */
		int at(int cx, int cy) {
			return field[cy + HIDDEN][cx];
		}

		void set(int cx, int cy, int v) {
			field[cy + HIDDEN][cx] = v;
		}

		private void refill() {
			while (bag.size() < 7) {
				List<Integer> next = new ArrayList<>(List.of(0, 1, 2, 3, 4, 5, 6));
				Collections.shuffle(next, random);
				bag.addAll(next);
			}
		}

		private int draw() {
			refill();
			int k = bag.removeFirst();
			refill();
			return k;
		}

		int next(int i) {
			return bag.get(i);
		}

		static int[][] cells(int kind, int turn) {
			int box = kind == 0 ? 3 : 2;
			int[][] out = new int[4][2];
			for (int i = 0; i < 4; i++) {
				int cx = BASE[kind][i * 2], cy = BASE[kind][i * 2 + 1];
				if (kind != 1) for (int t = 0; t < (turn & 3); t++) {
					int old = cx;
					cx = box - cy;
					cy = old;
				}
				out[i][0] = cx;
				out[i][1] = cy;
			}
			return out;
		}

		/** Appears just above the field and comes down one row at once. */
		void spawn(int k) {
			kind = k;
			turn = 0;
			x = 3;
			y = -2;
			fall = lock = resets = 0;
			kick = -1;
			if (!free(x, y, turn)) {
				over = true;
				return;
			}
			if (free(x, y + 1, turn)) y++;
			lowest = y;
		}

		boolean free(int px, int py, int t) {
			for (int[] c : cells(kind, t)) {
				int cx = px + c[0], cy = py + c[1];
				if (cx < 0 || cx >= W || cy >= H || cy < -HIDDEN || at(cx, cy) != 0) return false;
			}
			return true;
		}

		private boolean lying() {
			return !free(x, y + 1, turn);
		}

		/** A piece that is moved on the ground gets its half second again, up to fifteen times. */
		private void touched() {
			if (lock > 0 && resets < MOVES) {
				lock = 0;
				resets++;
			}
		}

		boolean move(int d) {
			if (over || !free(x + d, y, turn)) return false;
			x += d;
			kick = -1;
			touched();
			return true;
		}

		/** 1 clockwise, -1 the other way. */
		boolean rotate(int way) {
			if (over || kind == 1) return false;
			int to = turn + way & 3;
			int[][] kicks = (kind == 0 ? KICKS_I : KICKS)[way > 0 ? turn : to];
			for (int i = 0; i < 5; i++) {
				int dx = kicks[i][0] * way, dy = -kicks[i][1] * way;
				if (!free(x + dx, y + dy, to)) continue;
				x += dx;
				y += dy;
				turn = to;
				kick = i;
				touched();
				return true;
			}
			return false;
		}

		private void fallen() {
			y++;
			kick = -1;
			if (y > lowest) {
				lowest = y;
				resets = 0;
				lock = 0;
			}
		}

		/** Lets time pass; true when the piece has settled. */
		boolean pass(double ms) {
			if (over) return false;
			fall += ms;
			while (fall >= pace() && !lying()) {
				fall -= pace();
				fallen();
			}
			if (!lying()) return false;
			fall = 0;
			lock += ms;
			if (lock < LOCK && !(resets >= MOVES && lock > 0)) return false;
			settle();
			return true;
		}

		/** One row down by hand, a point each; on the ground it only waits. */
		boolean soft() {
			if (over || lying()) return false;
			fallen();
			fall = 0;
			score++;
			return true;
		}

		void drop() {
			if (over) return;
			int to = ghost();
			if (to > y) kick = -1;
			score += (to - y) * 2;
			y = to;
			settle();
		}

		int ghost() {
			int to = y;
			while (free(x, to + 1, turn)) to++;
			return to;
		}

		void hold() {
			if (over || swapped) return;
			int old = held;
			held = kind;
			spawn(old < 0 ? draw() : old);
			swapped = true;
		}

		int level() {
			return 1 + lines / 10;
		}

		/** Milliseconds for each row, by the official formula. */
		double pace() {
			int l = Math.min(level(), 20) - 1;
			return 1000 * Math.pow(0.8 - l * 0.007, l);
		}

		private boolean solid(int cx, int cy) {
			return cx < 0 || cx >= W || cy >= H || cy >= -HIDDEN && at(cx, cy) != 0;
		}

		/** 0 none, 1 mini, 2 full: a T turned into a place with three of its four corners taken. */
		private int spin() {
			if (kind != 2 || kick < 0) return 0;
			boolean[] c = {solid(x, y), solid(x + 2, y), solid(x + 2, y + 2), solid(x, y + 2)};
			int all = 0;
			for (boolean b : c) if (b) all++;
			if (all < 3) return 0;
			// the two corners beside the point of the T
			return c[turn] && c[turn + 1 & 3] || kick == 4 ? 2 : 1;
		}

		private void settle() {
			int spin = spin(), level = level();
			boolean seen = false;
			for (int[] c : cells(kind, turn)) {
				set(x + c[0], y + c[1], kind + 1);
				seen |= y + c[1] >= 0;
			}
			int full = 0;
			for (int r = field.length - 1; r >= 0; r--) {
				if (Arrays.stream(field[r]).allMatch(v -> v != 0)) {
					for (int k = r; k > 0; k--) field[k] = field[k - 1];
					field[0] = new int[W];
					full++;
					r++;
				}
			}
			feat = spin == 2 ? full == 0 ? "spin" : "spin" + full : spin == 1 ? "mini" : full == 0 ? "" : new String[] {"", "single", "double", "triple", "four"}[full];
			double points = spin == 2 ? new int[] {400, 800, 1200, 1600}[full] : spin == 1 ? new int[] {100, 200, 400, 400}[full] : new int[] {0, 100, 300, 500, 800}[full];
			if (full > 0) {
				boolean hard = spin > 0 || full == 4;
				if (hard && chain) points *= 1.5;
				combo++;
				points += 50 * combo;
				if (Arrays.stream(field).allMatch(row -> Arrays.stream(row).allMatch(v -> v == 0))) {
					points += hard && chain && full == 4 ? 3200 : new int[] {0, 800, 1200, 1800, 2000}[full];
					feat = "clear";
				}
				chain = hard;
			} else {
				combo = -1;
			}
			gained = (int) (points * level);
			score += gained;
			lines += full;
			swapped = false;
			if (!seen) over = true; // all of it above the field
			else spawn(draw());
		}
	}

	// ---- merging ores on a 4x4 field ----

	static final class Merge {
		/** The richest tile that sixteen cells allow. */
		static final int SIZE = 4, TOP = 17;
		/** 0 empty, then the ores from the poorest to the richest. */
		final int[] cells = new int[SIZE * SIZE];
		/** The last move for the animation: from, to, ore. */
		final List<int[]> slides = new ArrayList<>();
		final List<Integer> merged = new ArrayList<>();
		int score, spawned = -1;
		boolean over;
		private final Random random;

		Merge(Random random) {
			this.random = random;
			spawn();
			spawn();
		}

		private void spawn() {
			List<Integer> free = new ArrayList<>();
			for (int i = 0; i < cells.length; i++) if (cells[i] == 0) free.add(i);
			spawned = free.get(random.nextInt(free.size()));
			cells[spawned] = random.nextInt(10) == 0 ? 2 : 1;
		}

		boolean move(int dx, int dy) {
			if (over || !push(dx, dy)) return false;
			spawn();
			over = stuck();
			return true;
		}

		private boolean push(int dx, int dy) {
			slides.clear();
			merged.clear();
			boolean moved = false;
			for (int line = 0; line < SIZE; line++) {
				int to = 0, last = 0;
				for (int i = 0; i < SIZE; i++) {
					int from = cell(line, i, dx, dy), ore = cells[from];
					if (ore == 0) continue;
					cells[from] = 0;
					int before = to == 0 ? -1 : cell(line, to - 1, dx, dy), target;
					if (last == ore && ore < TOP) {
						target = before;
						cells[target] = ore + 1;
						score += 1 << ore + 1;
						merged.add(target);
						last = 0; // only once for each move
					} else {
						target = cell(line, to++, dx, dy);
						cells[target] = ore;
						last = ore;
					}
					slides.add(new int[] {from, target, ore});
					moved |= from != target;
				}
			}
			return moved;
		}

		/** The i-th cell of a line, counted from the wall towards which everything moves. */
		private static int cell(int line, int i, int dx, int dy) {
			int k = dx + dy > 0 ? SIZE - 1 - i : i;
			return dx != 0 ? line * SIZE + k : k * SIZE + line;
		}

		private boolean stuck() {
			for (int i = 0; i < cells.length; i++) {
				if (cells[i] == 0) return false;
				if (cells[i] == TOP) continue;
				if (i % SIZE < SIZE - 1 && cells[i] == cells[i + 1] || i + SIZE < cells.length && cells[i] == cells[i + SIZE]) return false;
			}
			return true;
		}

		int richest() {
			return Arrays.stream(cells).max().orElse(0);
		}
	}

	// ---- the flying chicken ----

	static final class Flap {
		static final double W = 148, H = 214, AT = 42, WIDE = 24, GAP = 66, RADIUS = 6;
		double y = H / 2, speed;
		/** How much of the way ahead is on the screen. */
		double seen = W;
		/** Left edge, middle of the gap, 1 when already counted. */
		final List<double[]> columns = new ArrayList<>();
		int score;
		boolean over, flying;
		double way;
		private final Random random;

		Flap(Random random) {
			this.random = random;
		}

		void flap() {
			if (over) return;
			flying = true;
			speed = -112;
		}

		double pace() {
			return 64; // always the same: only the gaps make it hard
		}

		void step(double dt) {
			if (over || !flying) return;
			speed = Math.min(190, speed + 390 * dt);
			y += speed * dt;
			way += pace() * dt;
			while (columns.isEmpty() || columns.getLast()[0] < seen - 84) {
				double low = GAP / 2 + 16, middle = low + random.nextDouble() * (H - 2 * low);
				// never further from the last one than the chicken can fly
				if (!columns.isEmpty()) middle = Math.clamp(middle, columns.getLast()[1] - 46, columns.getLast()[1] + 46);
				columns.add(new double[] {columns.isEmpty() ? W + 6 : columns.getLast()[0] + 90, middle, 0});
			}
			for (double[] c : columns) {
				c[0] -= pace() * dt;
				if (c[2] == 0 && c[0] + WIDE < AT - RADIUS) {
					c[2] = 1;
					score++;
				}
				boolean beside = AT + RADIUS > c[0] && AT - RADIUS < c[0] + WIDE;
				if (beside && (y - RADIUS < c[1] - GAP / 2 || y + RADIUS > c[1] + GAP / 2)) over = true;
			}
			columns.removeIf(c -> c[0] < -WIDE - 6);
			if (y > H - RADIUS) {
				y = H - RADIUS;
				over = true;
			}
			if (y < RADIUS) {
				y = RADIUS;
				speed = Math.max(0, speed);
			}
		}
	}

	// ---- the race on the rails ----

	static final class Run {
		static final int FENCE = 0, GATE = 1, TRAIN = 2;
		static final int EMERALD = 0, MAGNET = 1, TOTEM = 2;
		static final double AHEAD = 62, JUMP = 0.64, ROLL = 0.58;

		/** Something to avoid: starts at z and goes on for its length. */
		static final class Block {
			final int kind, lane;
			final double z, length;
			boolean done;

			Block(int kind, int lane, double z, double length) {
				this.kind = kind;
				this.lane = lane;
				this.z = z;
				this.length = length;
			}
		}

		/** Something to pick up. */
		static final class Prize {
			final int kind, lane;
			final double z, y;

			Prize(int kind, int lane, double z, double y) {
				this.kind = kind;
				this.lane = lane;
				this.z = z;
				this.y = y;
			}
		}

		final List<Block> blocks = new ArrayList<>();
		final List<Prize> prizes = new ArrayList<>();
		/** Lanes are -1, 0 and 1; x slides from one to the other. */
		int lane, from, emeralds;
		double x, y, way, time;
		double air = -1, roll, stumble, magnet, ghost;
		boolean totem, over;
		/** Events of the last steps, for the sounds; the screen clears them. */
		int picked, bumps, saved, power;
		private double next = 26;
		private int safe, sincePower;
		private final Random random;

		Run(Random random) {
			this.random = random;
			fill();
		}

		double pace() {
			return Math.min(27, 12 + way * 0.0085);
		}

		int score() {
			return (int) way + emeralds * 2;
		}

		void side(int d) {
			if (over || lane + d < -1 || lane + d > 1) return;
			from = lane;
			lane += d;
		}

		void jump() {
			if (over || air >= 0) return;
			air = 0;
			roll = 0;
		}

		void duck() {
			if (over) return;
			air = -1; // from a jump straight to the ground
			y = 0;
			roll = ROLL;
		}

		private void fill() {
			while (next < way + AHEAD) row();
		}

		/** One row: at least one lane can always be passed, and it is near the last one that could. */
		private void row() {
			double z = next;
			int go = Math.clamp(safe + random.nextInt(3) - 1, -1, 1);
			boolean trains = way + z > 90 && random.nextInt(5) < 2;
			double longest = 1;
			int pass = -1; // what stands in the lane that can be passed
			for (int l = -1; l <= 1; l++) {
				int kind;
				if (l == go) kind = random.nextInt(3) == 0 ? random.nextInt(2) : -1;
				else kind = trains ? random.nextInt(4) > 0 ? TRAIN : -1 : random.nextInt(5) - 2;
				if (kind < 0) continue;
				if (l == go) pass = kind;
				double length = kind == TRAIN ? 7 + random.nextInt(9) : 0.8;
				longest = Math.max(longest, length);
				blocks.add(new Block(kind, l, z, length));
			}
			// emeralds show the way; over a fence they draw the jump
			if (random.nextInt(4) > 0) {
				if (pass == FENCE) for (int i = -2; i <= 2; i++) prizes.add(new Prize(EMERALD, go, z + 0.4 + i * 1.5, i == 0 ? 1.7 : Math.abs(i) == 1 ? 1.3 : 0.4));
				else if (pass < 0) for (int i = 0; i < Math.max(4, longest / 1.8); i++) prizes.add(new Prize(EMERALD, go, z + i * 1.8, 0.4));
			}
			double gap = 6 + paceAt(z) * 0.62;
			if (++sincePower > 9 && random.nextInt(6) == 0) {
				sincePower = 0;
				prizes.add(new Prize(random.nextInt(3) == 0 ? TOTEM : MAGNET, go, z + longest + gap / 2, 0.5));
			}
			safe = go;
			next = z + longest + gap;
		}

		private static double paceAt(double z) {
			return Math.min(27, 12 + z * 0.0085);
		}

		void step(double dt) {
			if (over) return;
			time += dt;
			double before = way;
			way += pace() * dt;
			double speed = 7.5 * dt;
			x = Math.abs(lane - x) <= speed ? lane : x + Math.signum(lane - x) * speed;
			if (air >= 0) {
				air += dt;
				double t = air / JUMP;
				y = t >= 1 ? 0 : 4 * 1.75 * t * (1 - t);
				if (t >= 1) air = -1;
			}
			roll = Math.max(0, roll - dt);
			stumble = Math.max(0, stumble - dt);
			magnet = Math.max(0, magnet - dt);
			ghost = Math.max(0, ghost - dt);
			fill();
			for (Block b : blocks) {
				if (b.done || way < b.z || before > b.z + b.length || Math.abs(x - b.lane) > 0.55) continue;
				if (b.kind == FENCE && y > 0.75 || b.kind == GATE && roll > 0 || ghost > 0) continue;
				if (b.kind == TRAIN && before > b.z && lane == b.lane && from != lane) {
					// against the side of a train: back where one came from; twice in a short time is the end
					if (stumble > 0) {
						hit();
						break;
					}
					lane = from;
					stumble = 5;
					bumps++;
				} else if (b.kind != TRAIN || before <= b.z) {
					hit();
					b.done = true;
					break;
				}
			}
			for (int i = prizes.size() - 1; i >= 0; i--) {
				Prize p = prizes.get(i);
				double far = p.z - way;
				boolean near = Math.abs(far) < 0.7 && Math.abs(p.lane - x) < 0.5 && Math.abs(p.y - y) < 1.2;
				if (near || p.kind == EMERALD && magnet > 0 && far > -0.7 && far < 3) {
					prizes.remove(i);
					if (p.kind == EMERALD) {
						emeralds++;
						picked++;
					} else {
						power++;
						if (p.kind == MAGNET) magnet = 9;
						else totem = true;
					}
				} else if (far < -5) {
					prizes.remove(i);
				}
			}
			blocks.removeIf(b -> b.z + b.length < way - 5);
		}

		private void hit() {
			if (totem) {
				totem = false;
				ghost = 1.6;
				saved++;
			} else {
				over = true;
			}
		}
	}

	// ---- black jack; only play chips ----

	/** The rules of the casinos: six decks, the bank stands on 17, blackjack pays 3 to 2, pairs can be split, insurance against an ace. */
	static final class Jack {
		static final int START = 1000, MOST = 99_999_999, DECKS = 6, HANDS = 4;

		/** The cards of the player; more than one after a split. */
		static final class Hand {
			final List<Integer> cards = new ArrayList<>();
			int bet;
			/** Two aces that were split: one card each and no more. */
			boolean aces, closed;
			/** win, lose, push, natural, bust; empty while the game goes on. */
			String outcome = "";
		}

		/** Card: rank 1-13 plus suit * 13. */
		final List<Hand> hands = new ArrayList<>();
		final List<Integer> dealer = new ArrayList<>();
		private List<Integer> shoe = new ArrayList<>();
		int chips, won, at, insurance;
		boolean playing;
		/** Waiting for a yes or a no to the insurance. */
		boolean asking;
		private final Random random;

		Jack(int chips, Random random) {
			this.chips = chips < 10 ? START : chips;
			this.random = random;
		}

		static int rank(int card) {
			return (card - 1) % 13 + 1;
		}

		static int suit(int card) {
			return (card - 1) / 13;
		}

		static int worth(int card) {
			return Math.min(10, rank(card));
		}

		static int total(List<Integer> hand) {
			int sum = 0;
			boolean ace = false;
			for (int c : hand) {
				sum += worth(c);
				ace |= rank(c) == 1;
			}
			return ace && sum <= 11 ? sum + 10 : sum;
		}

		private static boolean natural(List<Integer> hand) {
			return hand.size() == 2 && total(hand) == 21;
		}

		Hand hand() {
			return hands.get(Math.min(at, hands.size() - 1));
		}

		int bets() {
			return hands.stream().mapToInt(h -> h.bet).sum();
		}

		void deal(int amount) {
			if (playing || amount < 1 || amount > chips) return;
			// shuffled again when a quarter of the shoe is left
			if (shoe.size() < DECKS * 52 / 4) {
				shoe = new ArrayList<>();
				for (int d = 0; d < DECKS; d++) for (int i = 1; i <= 52; i++) shoe.add(i);
				Collections.shuffle(shoe, random);
			}
			begin(amount, shoe);
		}

		/** Starts with known cards; the first go to player, dealer, player, dealer. The second of the dealer is hidden. */
		void begin(int amount, List<Integer> cards) {
			shoe = cards;
			hands.clear();
			dealer.clear();
			Hand h = new Hand();
			h.bet = amount;
			hands.add(h);
			chips -= amount;
			won = at = insurance = 0;
			playing = true;
			for (int i = 0; i < 2; i++) {
				h.cards.add(shoe.removeFirst());
				dealer.add(shoe.removeFirst());
			}
			asking = rank(dealer.getFirst()) == 1 && chips >= (amount + 1) / 2;
			if (!asking) look();
		}

		/** Half the bet that the bank has a blackjack; pays 2 to 1. */
		void insure(boolean yes) {
			if (!asking) return;
			asking = false;
			if (yes) {
				insurance = hand().bet / 2;
				chips -= insurance;
			}
			look();
		}

		/** With an ace or a ten the bank looks at its hidden card before anybody plays. */
		private void look() {
			if (natural(dealer) || natural(hand().cards)) finish();
		}

		boolean canHit() {
			return playing && !asking;
		}

		void hit() {
			if (!canHit()) return;
			hand().cards.add(shoe.removeFirst());
			if (total(hand().cards) >= 21) next();
		}

		boolean canDouble() {
			return canHit() && hand().cards.size() == 2 && chips >= hand().bet;
		}

		void twice() {
			if (!canDouble()) return;
			chips -= hand().bet;
			hand().bet *= 2;
			hand().cards.add(shoe.removeFirst());
			next();
		}

		boolean canSplit() {
			List<Integer> c = playing ? hand().cards : List.of();
			return canHit() && c.size() == 2 && worth(c.get(0)) == worth(c.get(1)) && hands.size() < HANDS && chips >= hand().bet && !hand().aces;
		}

		void split() {
			if (!canSplit()) return;
			Hand a = hand(), b = new Hand();
			chips -= a.bet;
			b.bet = a.bet;
			b.cards.add(a.cards.removeLast());
			hands.add(at + 1, b);
			a.aces = b.aces = rank(b.cards.getFirst()) == 1;
			a.cards.add(shoe.removeFirst());
			b.cards.add(shoe.removeFirst());
			if (a.aces) {
				a.closed = b.closed = true;
				next();
			} else if (total(a.cards) == 21) {
				next();
			}
		}

		void stand() {
			if (canHit()) next();
		}

		/** To the next hand that can still play; after the last one it is the turn of the bank. */
		private void next() {
			hand().closed = true;
			while (at < hands.size() && (hands.get(at).closed || total(hands.get(at).cards) >= 21)) at++;
			if (at < hands.size()) return;
			if (hands.stream().anyMatch(h -> total(h.cards) <= 21)) while (total(dealer) < 17) dealer.add(shoe.removeFirst());
			finish();
		}

		private void finish() {
			int back = 0, spent = insurance, bank = total(dealer);
			boolean theirs = natural(dealer);
			for (Hand h : hands) {
				int mine = total(h.cards);
				boolean own = hands.size() == 1 && natural(h.cards);
				h.outcome = mine > 21 ? "bust" : own && theirs ? "push" : own ? "natural" : theirs ? "lose" : bank > 21 || mine > bank ? "win" : mine == bank ? "push" : "lose";
				back += switch (h.outcome) {
					case "win" -> h.bet * 2;
					case "natural" -> h.bet + h.bet * 3 / 2;
					case "push" -> h.bet;
					default -> 0;
				};
				spent += h.bet;
			}
			if (theirs) back += insurance * 3;
			won = back - spent;
			chips = Math.min(MOST, chips + back);
			playing = false;
		}
	}
}
