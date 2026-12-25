package dev.resurgence.phone.client;

import java.awt.image.BufferedImage;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/** Things that happen over the screen, and the secrets of the phone. Nothing here leaves this computer. */
final class Fx {
	private Fx() {}

	enum Kind { CONFETTI, SNOW, DIAMONDS, CRACK, EYES, PARTY }

	static final List<String> SECRETS = List.of("builder", "creeper", "diamond", "herobrine", "villager", "party", "words", "pig");
	private static final int[] PAPER = {0xFFF4B92E, 0xFF3D7DF6, 0xFFEF5078, 0xFF35B65E, 0xFFF4802E, 0xFF9159EE};
	private static Kind kind;
	private static long since;
	private static int length;

	static void start(Kind what, int millis) {
		kind = what;
		since = System.currentTimeMillis();
		length = millis;
		PhoneUi.dirty();
	}

	/** The snow is not drawn on the screen: it falls by itself, see {@link #flakes}. */
	static boolean running() {
		return kind != null && kind != Kind.SNOW;
	}

	static boolean party() {
		return kind == Kind.PARTY;
	}

	/** Remembers a secret; tells how many are left the first time. */
	static void found(String secret) {
		List<String> have = Store.settings.secrets;
		if (have.contains(secret)) return;
		have.add(secret);
		Store.saveSettings();
		PhoneUi.note(new PhoneUi.Note("spark", 0xFFE0A21B, PhoneUi.tr("secret"), PhoneUi.tr(have.size() == SECRETS.size() ? "secret.all" : "secret.count", have.size(), SECRETS.size()),
				PhoneUi.App.SETTINGS, null, "secret"));
	}

	static boolean has(String secret) {
		return Store.settings.secrets.contains(secret);
	}

	static boolean all() {
		return Store.settings.secrets.size() >= SECRETS.size();
	}

	private static void play(SoundEvent sound, float pitch) {
		CallClient.play(sound, pitch);
	}

	// ---- words in the chat ----

	/** Some words come with a small show, on the phone that writes and on the one that reads. */
	static void word(String text) {
		String s = " " + text.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}0-9]+", " ") + " ";
		if (contains(s, "buon natale", "merry christmas", "neve", "snow")) start(Kind.SNOW, 7000);
		else if (contains(s, "auguri", "buon compleanno", "happy birthday", "congratulazioni", "congrats", "complimenti", "gg")) {
			start(Kind.CONFETTI, 4500);
			play(SoundEvents.FIREWORK_ROCKET_TWINKLE, 1.2F);
		} else if (contains(s, "diamanti", "diamonds")) start(Kind.DIAMONDS, 4500);
		else return;
		found("words");
	}

	private static boolean contains(String s, String... words) {
		for (String w : words) if (s.contains(" " + w + " ")) return true;
		return false;
	}

	// ---- secret numbers ----

	/** Numbers that spell a word on the keys. Returns false for a number that is not one of them. */
	static boolean number(String n) {
		switch (n) {
			case "2733737" -> { // creeper
				play(SoundEvents.CREEPER_PRIMED, 1);
				start(Kind.CRACK, 9000);
				found("creeper");
			}
			case "3426663", "342626843" -> { // diamond, diamanti
				play(SoundEvents.PLAYER_LEVELUP, 1.2F);
				start(Kind.DIAMONDS, 6000);
				found("diamond");
			}
			case "437627463", "666" -> { // herobrine
				play(SoundEvents.AMBIENT_CAVE.value(), 0.8F);
				start(Kind.EYES, 4200);
				found("herobrine");
			}
			case "84552437", "118" -> { // villager
				play(SoundEvents.VILLAGER_AMBIENT, 1);
				PhoneUi.toast(PhoneUi.tr("dial.villager"));
				found("villager");
			}
			case "*#06#" -> PhoneUi.toast("IMEI 64-1.21.11-2009");
			default -> {
				return false;
			}
		}
		return true;
	}

	// ---- keys on the home screen ----

	private static final int[] CODE = {265, 265, 264, 264, 263, 262, 263, 262, 66, 65};
	private static int at;

	static void key(int key) {
		at = key == CODE[at] ? at + 1 : key == CODE[0] ? at == 2 ? 2 : 1 : 0;
		if (at < CODE.length) return;
		at = 0;
		play(SoundEvents.PLAYER_LEVELUP, 1.6F);
		start(Kind.PARTY, 12_000);
		found("party");
	}

	// ---- drawing ----

	/** Snow on the home screen around Christmas. */
	static boolean winter() {
		int day = LocalDate.now().getMonthValue() * 100 + LocalDate.now().getDayOfMonth();
		return Store.settings.seasons && (day >= 1218 || day <= 106);
	}

	/** One flake: its centre and half of its side in units of the glass, and how strong it is, up to 255. */
	interface Flake {
		void at(double x, double y, double size, int alpha);
	}

	private static final BufferedImage DOT = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
	private static Moving dot;

	/** A round white point, the picture of every flake. */
	static net.minecraft.resources.Identifier dot() {
		if (dot == null) {
			var g = DOT.createGraphics();
			g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
			g.fillOval(2, 2, 28, 28);
			g.dispose();
			int[] px = Pictures.pixels(DOT);
			for (int i = 0; i < px.length; i++) px[i] |= 0xFFFFFF; // no dark edge
			dot = new Moving("dot", false);
			dot.show(DOT);
		}
		return dot.id;
	}

	/** Flakes that fall now behind the apps (false), or over everything (true). */
	static boolean snows(Ui ui, boolean over) {
		if (over && kind == Kind.SNOW && System.currentTimeMillis() - since > length) kind = null;
		return ui == PhoneUi.MAIN && (over ? kind == Kind.SNOW : ui.snow);
	}

	/**
	 * Where each flake is at this moment, on a glass of this size. The graphics card draws them over the finished screen:
	 * painting the whole screen again for each step of the snow cost the game its frames.
	 */
	static void flakes(boolean over, double w, double h, Flake to) {
		long ms = System.currentTimeMillis();
		double t = ms % 3_600_000 / 1000.0, strength = over ? Math.clamp((length - ms + since) / 800.0, 0, 1) : 0.8, wide = w + 10, high = h + 10;
		Random r = new Random(5);
		for (int i = 0; i < (over ? 90 : 46); i++) {
			double size = 0.6 + r.nextDouble() * 1.3, speed = 9 + size * 11, x = r.nextDouble() * wide, start = r.nextDouble() * high, wave = r.nextDouble() * 6;
			// the picture has an edge of two points around the disc
			to.at((x + Math.sin(t * 0.8 + wave) * 5 + wide) % wide - 5, (start + t * speed) % high - 5, size * 16 / 14, (int) (strength * (110 + size * 70)));
		}
	}

	static void draw(Ui ui) {
		if (kind == null) return;
		long now = System.currentTimeMillis() - since;
		if (now > length) {
			kind = null;
			return;
		}
		double t = now / 1000.0, fade = Math.min(1, (length - now) / 800.0);
		Random r = new Random(since);
		switch (kind) {
			case SNOW -> {}
			case CONFETTI, PARTY -> {
				for (int i = 0; i < 70; i++) {
					double x = r.nextDouble() * ui.w, speed = 70 + r.nextDouble() * 70, delay = r.nextDouble() * (length / 1000.0 - 1.5), spin = r.nextDouble() * 9, y = (t - delay) * speed - 6;
					int color = PAPER[r.nextInt(PAPER.length)];
					double w = 1 + 2.6 * Math.abs(Math.sin(t * 5 + spin));
					if (y > -6 && y < ui.h + 5) ui.round(x + Math.sin(t * 2 + spin) * 6 - w / 2, y, w, 4.4, 0.6, color);
				}
			}
			case DIAMONDS -> {
				BufferedImage gem = Pictures.texture("item/diamond");
				for (int i = 0; i < 46; i++) {
					double x = r.nextDouble() * (ui.w - 10), speed = 90 + r.nextDouble() * 90, delay = r.nextDouble() * (length / 1000.0 - 1.8), y = (t - delay) * speed - 16;
					if (gem != null && y > -16 && y < ui.h) ui.picture(gem, x, y, 14, 14);
				}
			}
			case CRACK -> {
				if (t < 1.5) { // the fuse
					if ((int) (t * 6) % 2 == 1) ui.fill(0x70FFFFFF);
					return;
				}
				if (t < 1.6) {
					if (now - 1500 < 60) play(SoundEvents.GENERIC_EXPLODE.value(), 1.1F);
					ui.fill(0xFFFFFFFF);
					return;
				}
				int glass = (int) (230 * fade) << 24;
				for (int i = 0; i < 17; i++) {
					double a = i * Math.PI * 2 / 17 + r.nextDouble() * 0.25, x = ui.w / 2 + 12, y = ui.h / 2 - 10;
					List<double[]> points = new ArrayList<>();
					points.add(new double[] {x, y});
					for (int k = 0; k < 9; k++) {
						a += (r.nextDouble() - 0.5) * 0.7;
						double step = 9 + r.nextDouble() * 26;
						x += Math.cos(a) * step;
						y += Math.sin(a) * step;
						points.add(new double[] {x, y});
					}
					for (int k = 1; k < points.size(); k++) {
						double[] p = points.get(k - 1), q = points.get(k);
						ui.line(p[0] + 0.5, p[1] + 0.5, q[0] + 0.5, q[1] + 0.5, 1.1, glass & 0x90FFFFFF);
						ui.line(p[0], p[1], q[0], q[1], 0.6, glass | 0xFFFFFF);
					}
				}
				ui.disc(ui.w / 2 + 12, ui.h / 2 - 10, 5, glass | 0xF0F0F0);
				ui.center(PhoneUi.tr("aw_man"), ui.w / 2, ui.h - 28, 3, (int) (255 * fade) << 24 | 0xFFFFFF);
			}
			case EYES -> {
				double dark = Math.min(1, t / 0.8) * fade;
				ui.fill((int) (250 * dark) << 24);
				double cx = ui.w / 2, cy = ui.h / 2 - 23;
				if (t < 1.2) return;
				boolean blink = t > 2.4 && t < 2.52;
				int eye = (int) (255 * Math.min(1, (t - 1.2) / 0.5) * fade) << 24 | 0xFFFFFF;
				if (!blink) for (int s = -1; s <= 1; s += 2) {
					ui.round(cx + s * 24 - 13, cy, 26, 13, 2, eye & 0x30FFFFFF);
					ui.rect(cx + s * 24 - 10, cy + 2, 20, 9, eye);
				}
			}
		}
	}

	private static long nextLook;

	/** Now and then, on dark nights, somebody looks out of the lock screen. */
	static void watcher(Ui ui) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) return;
		long time = Math.floorMod(mc.level.getDayTime(), 24000L), now = System.currentTimeMillis();
		if (time < 17_500 || time > 18_500) return;
		if (nextLook == 0 || now > nextLook + 700) nextLook = now + 6000 + new Random().nextInt(20_000);
		if (now < nextLook) return;
		for (int s = -1; s <= 1; s += 2) ui.rect(80 + s * 6 - 2.5, PhoneUi.low(236), 5, 2.4, 0xC0FFFFFF);
	}
}
