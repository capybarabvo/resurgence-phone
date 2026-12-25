package dev.resurgence.phone.client;

import static dev.resurgence.phone.client.PhoneUi.*;

/** The black pill around the front camera: it grows for the song that plays, and for a call that goes on behind an app. */
final class Island {
	private Island() {}

	private static final long GROW = 180, STAY = 8000;
	private static final int GREEN = 0xFF1ED760;
	private static boolean wide, taken;
	private static long since;

	private static boolean call() {
		return CallClient.active() && app != App.CALL;
	}

	/** Not where the song is already on the screen, nor over a picture that fills the glass. */
	private static boolean on() {
		if (ui.lie || app == App.CAMERA || app == App.TUBE && Tube.covers()) return false;
		return call() || app != App.TUNES && app != App.LOCK && !Tunes.PAGE.text("song").isEmpty() && (wide || Tunes.playing());
	}

	static boolean moving() {
		return System.currentTimeMillis() - since < GROW + 50;
	}

	private static void size(boolean big) {
		if (wide == big) return;
		wide = big;
		since = System.currentTimeMillis();
	}

	private static double[] box() {
		double t = Math.min(1, (System.currentTimeMillis() - since) / (double) GROW), s = wide ? 1 - (1 - t) * (1 - t) : (1 - t) * (1 - t);
		double w = 52 + 92 * s;
		return new double[] {80 - w / 2, 3, w, 10.4 + 53.6 * s};
	}

	/** It lies above the app, so it gets the click first. */
	static void take() {
		if (!on() || call()) size(false);
		else if (wide && System.currentTimeMillis() - since > STAY && !over()) size(false);
		taken = false;
		if (!ui.click || !on()) return;
		if (over()) taken = true;
		else if (wide) size(false);
		else return;
		ui.click = false;
	}

	private static boolean over() {
		double[] b = box();
		return ui.hover(b[0], b[1], b[2], b[3]);
	}

	static void draw() {
		if (!on()) return;
		double[] b = box();
		ui.round(b[0], b[1], b[2], b[3], Math.min(14, b[3] / 2), 0xFF000000);
		ui.click = taken;
		if (call()) {
			int color = CallClient.sharing ? 0xFFFF453A : 0xFF30D158;
			ui.icon(CallClient.sharing ? "share" : "call", 61, 8.2, 1.8, color);
			ui.right(CallClient.clock(), 103, 6, 2, color);
			if (taken) go(App.CALL);
		} else if (!wide) {
			if (!moving()) {
				cover(57, 4.7, 7, 2);
				bars(94, 8.2, 6);
			}
			if (taken) size(true);
		} else if (!moving()) {
			cover(17, 12, 26, 5);
			ui.text(ui.trim(Tunes.PAGE.text("song"), 78, 2.6), 49, 15, 2.6, WHITE);
			ui.text(ui.trim(Tunes.PAGE.text("artist"), 78, 2), 49, 27, 2, 0xFFA8AAB2);
			bars(134, 18, 9);
			if (!buttons(80, 52, 28)) {
				if (ui.clicked(10, 5, 140, 36)) {
					size(false);
					go(App.TUNES);
				}
			} else since = System.currentTimeMillis() - GROW - 50; // stays while it is used
		}
		ui.click = false;
	}

	/** The song on the locked screen. True when it was opened. */
	static boolean card(double x, double y) {
		ui.round(x, y, 144, 34, 9, 0xC0101116);
		cover(x + 5, y + 5, 24, 4);
		ui.text(ui.trim(Tunes.PAGE.text("song"), 58, 2.4), x + 34, y + 9, 2.4, WHITE);
		ui.text(ui.trim(Tunes.PAGE.text("artist"), 58, 2), x + 34, y + 20, 2, 0xFFC4C6CE);
		return !buttons(x + 117, y + 17, 16) && ui.clicked(x, y, 144, 34);
	}

	/** Back, play and next; true when one was pressed. */
	private static boolean buttons(double cx, double cy, double apart) {
		if (ui.roundButton("prev", cx - apart, cy, 7.5, 0, WHITE)) Tunes.previous();
		else if (ui.roundButton(Tunes.playing() ? "pause" : "play", cx, cy, 8, 0, WHITE)) Tunes.toggle();
		else if (ui.roundButton("next", cx + apart, cy, 7.5, 0, WHITE)) Tunes.next();
		else return false;
		return true;
	}

	private static void cover(double x, double y, double side, double r) {
		var img = Tunes.cover;
		if (img == null) img = Pictures.own("app/craftunes");
		if (img == null) return;
		int n = Math.min(img.getWidth(), img.getHeight());
		ui.cut(img, (img.getWidth() - n) / 2, (img.getHeight() - n) / 2, n, n, x, y, side, side, r);
	}

	private static void bars(double x, double cy, double high) {
		long step = Tunes.playing() ? System.currentTimeMillis() / 250 : 0;
		for (int i = 0; i < 4; i++) {
			double h = step == 0 ? 1.4 : high * (0.35 + 0.65 * Math.abs(Math.sin(step * 1.7 + i * 2.1)));
			ui.round(x + i * 2.4, cy - h / 2, 1.4, h, 0.7, GREEN);
		}
	}
}
