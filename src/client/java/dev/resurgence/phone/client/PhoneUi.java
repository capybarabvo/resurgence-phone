package dev.resurgence.phone.client;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.PlayerSkin;

/** The phone's own system: lock screen, home and apps. */
public final class PhoneUi {
	private PhoneUi() {}

	enum App { LOCK, HOME, CALLS, CONTACTS, MESSAGES, CHAT, CAMERA, ALBUM, PHOTO, SEND, CLOCK, SETTINGS, CALL, ADD, INSTA, IPOST, ICOMMENTS, IPROFILE, SHADE, DIAL, GAMES, GAME, DUELS, BOARD, RANK }

	private record Person(UUID id, String name, boolean online) {}
	/** Ref is the match a notification of the games is about. */
	record Note(String icon, int color, String title, String body, App target, UUID who, String ref) {}

	static final Ui ui = new Ui();
	static App app = App.LOCK;

	static final int[] ACCENTS = {0xFF0A84FF, 0xFFA05CF0, 0xFFFF7A2F, 0xFF2FB457, 0xFFD9A011};
	private static final int SKULK = 5;
	static final int WHITE = 0xFFFFFFFF, SOFT = 0xFFC9CBD2, GLASS = 0x80303238, RED = 0xFFF0453E, GREEN = 0xFF30B457;
	/** Colours of the light or dark look; see {@link #look}. */
	static int INK, DIM, PANEL, BASE, FIELD, LINE, HOVER;

	static void look() {
		boolean light = Store.settings.light;
		INK = light ? 0xFF16171A : 0xFFF4F5F7;
		DIM = light ? 0xFF6E7078 : 0xFF9A9CA5;
		BASE = light ? 0xFFF1F2F6 : 0xFF0C0D10;
		PANEL = light ? 0xFFFFFFFF : 0xFF1C1D21;
		FIELD = light ? 0xFFDFE1E8 : 0xFF2D2F35;
		LINE = light ? 0x20000000 : 0x20FFFFFF;
		HOVER = light ? 0x10000000 : 0x16FFFFFF;
	}
	static boolean hintSeen;
	static final String[] MODES = {"photo", "selfie", "portrait"};
	static final String[] FILTERS = {"natural", "warm", "cold", "mono", "sculk"};

	static boolean dirty = true, hoverDirty;
	static long lastDraw, appSince, toastUntil, flashUntil, shotAt;
	static String toast = "";
	private static Note banner;
	private static long bannerUntil;
	private static App under = App.HOME;
	static double scroll;
	static UUID chatWith;
	static String photo = "";
	static App photoBack = App.ALBUM;
	static boolean pickForChat, pickForInsta, deleteAsked;
	private static boolean managing;
	private static UUID removing;
	static final StringBuilder input = new StringBuilder();
	static final List<Note> notes = new ArrayList<>();

	static int mode, timer;
	static boolean flash;
	static float zoom = 1;
	static long watchStart, watchHeld;
	static boolean watchRuns;
	static long drawNanos, draws, pressedAt;

	static String tr(String key, Object... args) {
		return I18n.get("resurgence_phone." + key, args);
	}

	static int accent() {
		if (Fx.party()) return java.awt.Color.HSBtoRGB(System.currentTimeMillis() % 2400 / 2400F, 0.75F, 1);
		return ACCENTS[Math.floorMod(Store.settings.accent, accents())];
	}

	/** Gold is the reward for all the secrets. */
	private static int accents() {
		return Fx.all() ? 5 : 4;
	}

	/** The dark look of the first phone comes back for those who find it. */
	private static int walls() {
		return Fx.has("builder") ? 6 : 5;
	}

	static void dirty() {
		dirty = true;
	}

	static void dirtySlow() {
		if (System.nanoTime() - lastDraw > 900_000_000L) dirty = true;
	}

	static void toast(String text) {
		toast = text;
		toastUntil = System.currentTimeMillis() + 2200;
		dirty();
	}

	static void go(App next) {
		if (banner != null && banner.target == next) banner = null;
		app = next;
		appSince = System.currentTimeMillis();
		scroll = 0;
		deleteAsked = managing = false;
		removing = null;
		InstaUi.reset();
		if (next == App.CONTACTS || next == App.CHAT || next == App.ADD) Link.hurry();
		if (next == App.HOME || next == App.CHAT) pickForInsta = false;
		if (next == App.DIAL) number = "";
		if (next == App.CALLS) {
			Store.book.missedCalls = 0;
			Store.saveBook();
		}
		if (next == App.CAMERA) {
			if (!hintSeen) toast(tr("hint.look"));
			hintSeen = true;
			mode = 0;
			zoom = 1;
		}
		dirty();
	}

	static void showCall() {
		go(App.CALL);
	}

	static void callEnded() {
		// with the phone away the missed call must stay marked as new
		if (app == App.CALL) go(PhoneView.open() ? App.CALLS : App.LOCK);
	}

	static void lock() {
		if (!CallClient.active()) go(App.LOCK);
	}

	static void newWorld() {
		notes.clear();
		banner = null;
		PhoneHud.clear();
		input.setLength(0);
		go(App.LOCK);
	}

	/** Opens the conversation; used by contacts, calls and notifications. */
	static void chat(UUID id) {
		Store.Contact c = Store.contact(id);
		if (c == null) return;
		chatWith = id;
		c.unread = 0;
		Store.saveBook();
		notes.removeIf(n -> id.equals(n.who));
		go(App.CHAT);
	}

	static void onMessage(UUID from, Store.Contact c, Store.Message m, byte[] jpeg) {
		if (jpeg.length > 0) {
			try {
				m.photo = Store.savePhoto(Pictures.fromJpeg(jpeg, 1024), "in_", 0.85F);
			} catch (IOException e) {
				m.text = tr("photo_broken");
			}
		}
		Store.addMessage(c, m);
		String shown = m.photo.isEmpty() ? m.text : tr("a_photo");
		if (PhoneView.open() && app == App.CHAT && from.equals(chatWith)) {
			Fx.word(m.text);
			scroll = 0;
		} else {
			c.unread++;
			note(new Note("message", 0xFF30B457, c.name, shown, App.CHAT, from, null));
		}
		CallClient.play(SoundEvents.SCULK_CLICKING, 1.3F);
		dirty();
	}

	static void note(Note n) {
		if (n.ref != null) notes.removeIf(o -> n.ref.equals(o.ref));
		notes.addFirst(n);
		while (notes.size() > 5) notes.removeLast();
		if (PhoneView.open() && app != App.LOCK) {
			banner = n;
			bannerUntil = System.currentTimeMillis() + 4500;
		}
		PhoneHud.notice(n);
		dirty();
	}

	static void instaNotice(String who, String text) {
		note(new Note("insta", 0xFFD6457A, who, text, App.INSTA, null, null));
		CallClient.play(SoundEvents.SCULK_CLICKING, 1.6F);
	}

	static void follow(Note n) {
		if (n == banner) banner = null;
		if (n.target == App.CHAT) {
			chat(n.who);
		} else if (n.ref != null) {
			notes.remove(n);
			GamesUi.follow(n.ref);
		} else {
			notes.remove(n);
			go(n.target);
		}
	}

	static boolean insta() {
		return app == App.INSTA || app == App.ICOMMENTS || app == App.IPROFILE || app == App.IPOST;
	}

	static void sendText() {
		String s = input.toString().strip();
		if (s.isEmpty() || chatWith == null) return;
		input.setLength(0);
		post(chatWith, s, "");
		Fx.word(s);
	}

	static void post(UUID to, String text, String photoName) {
		Store.Contact c = Store.contact(to);
		if (c == null) return;
		Store.Message m = new Store.Message();
		m.mine = true;
		m.id = UUID.randomUUID().toString();
		m.text = text;
		m.photo = photoName;
		m.time = System.currentTimeMillis();
		Friends.deliver(to, m);
		Store.addMessage(c, m);
		CallClient.play(SoundEvents.SCULK_CLICKING, 1.8F);
		scroll = 0;
		dirty();
	}

	// ---- input from the screen ----

	static void mouse(double x, double y) {
		if (Math.abs(x - ui.mouseX) + Math.abs(y - ui.mouseY) > 0.4) {
			hoverDirty = true;
			if (GamesUi.dragging()) dirty = true;
		}
		ui.mouseX = x;
		ui.mouseY = y;
	}

	static void press() {
		ui.click = true;
		pressedAt = System.nanoTime();
		dirty();
	}

	static void release() {
		ui.release = true;
		dirty();
	}

	/** A key for the game on the screen; false when it means nothing there. */
	static boolean key(int key, boolean again) {
		if (app == App.HOME && !again) Fx.key(key);
		if (app != App.GAME || !GamesUi.key(key, again)) return false;
		dirty();
		return true;
	}

	/** True where the mouse has nothing to press: beside the phone and on the picture of the camera. */
	static boolean free() {
		double x = ui.mouseX, y = ui.mouseY;
		if (x < 0 || x >= Ui.W || y < 0 || y >= Ui.H) return true;
		return app == App.CAMERA ? y > 26 && y < 238 && x < 139 : app == App.CALL && y > 56 && y < 208;
	}

	static void wheel(double amount) {
		if (app == App.CAMERA) {
			setZoom(zoom * (float) Math.pow(1.12, amount));
		} else {
			ui.wheel += amount;
		}
		dirty();
	}

	static boolean typing() {
		return app == App.CHAT || app == App.IPOST || app == App.ICOMMENTS || app == App.DIAL;
	}

	static void type(String s) {
		if (app == App.DIAL) {
			for (String c : s.split("")) if (List.of(KEYS).contains(c)) press(c);
			return;
		}
		int max = app == App.CHAT ? Friends.MAX_TEXT : app == App.IPOST ? Insta.MAX_CAPTION : Insta.MAX_COMMENT;
		StringBuilder text = new StringBuilder(app == App.CHAT ? input.toString() : InstaUi.draft);
		for (int cp : s.codePoints().toArray()) {
			if (cp >= 32 && cp != 127 && text.length() < max - 1) text.appendCodePoint(cp);
		}
		written(text.toString());
	}

	private static void written(String s) {
		if (app == App.CHAT) {
			input.setLength(0);
			input.append(s);
		} else {
			InstaUi.draft = s;
		}
		dirty();
	}

	static void erase() {
		if (app == App.DIAL) {
			if (!number.isEmpty()) number = number.substring(0, number.length() - 1);
			dirty();
			return;
		}
		String s = app == App.CHAT ? input.toString() : InstaUi.draft;
		if (!s.isEmpty()) written(s.substring(0, s.offsetByCodePoints(s.length(), -1)));
	}

	static void enter() {
		if (app == App.CHAT) sendText();
		else if (app == App.DIAL) callNumber();
		else if (app == App.IPOST) InstaUi.publish(photo);
		else if (app == App.ICOMMENTS) InstaUi.sendComment();
		else if (app == App.CAMERA) shutter();
		else if (app == App.LOCK) go(App.HOME);
	}

	/** Returns false when there is nothing to go back to and the phone should be lowered. */
	static boolean back() {
		switch (app) {
			case LOCK, HOME, CALL -> {
				return false;
			}
			case CHAT -> go(App.MESSAGES);
			case PHOTO -> go(photoBack);
			case SEND -> go(App.PHOTO);
			case ADD -> go(App.CONTACTS);
			case SHADE -> go(under);
			case DIAL -> go(App.CALLS);
			case GAME, DUELS, BOARD, RANK -> GamesUi.back();
			case IPOST, ICOMMENTS, IPROFILE -> {
				InstaUi.draft = "";
				go(App.INSTA);
			}
			case ALBUM -> go(pickForInsta ? App.INSTA : pickForChat ? App.CHAT : App.HOME);
			default -> go(App.HOME);
		}
		return true;
	}

	// ---- frame ----

	/** Sets the camera for the current app and redraws the screen when something changed. */
	static void frame() {
		boolean seen = PhoneView.visible();
		boolean cameraApp = app == App.CAMERA && PhoneView.open();
		Lens.wanted = seen && (cameraApp || CallClient.active() && CallClient.camera && CallClient.state != CallClient.State.INCOMING);
		if (cameraApp) {
			Lens.front = mode == 1;
			Lens.portrait = mode == 2;
			Lens.zoom = zoom;
			Lens.width = 480;
			Lens.height = 640;
			Lens.fps = 30;
		} else {
			Lens.portrait = Lens.night = false;
			Lens.filter = 0;
			Lens.zoom = 1;
			Lens.width = 360;
			Lens.height = 720;
			Lens.fps = 20;
		}
		GamesUi.tick();
		if (!seen) return;
		long now = System.nanoTime();
		long sinceDraw = now - lastDraw;
		boolean moving = System.currentTimeMillis() < Math.max(toastUntil + 100, Math.max(flashUntil + 100, Math.max(appSince + 200, banner == null ? 0 : bannerUntil + 100)))
				|| shotAt > 0 || app == App.CLOCK && watchRuns || app == App.ADD && !Link.reachable() || GamesUi.animated() || Fx.running() || CallClient.state == CallClient.State.RINGING || CallClient.state == CallClient.State.INCOMING;
		// snow falls slowly: a few pictures a second are enough
		if ((app == App.LOCK || app == App.HOME) && (Fx.winter() || app == App.LOCK) && sinceDraw > (Fx.winter() ? 70_000_000L : 200_000_000L)) dirty = true;
		boolean need = ui.click || ui.release || dirty && sinceDraw > 25_000_000L || hoverDirty && sinceDraw > 65_000_000L || moving && sinceDraw > (GamesUi.fast() ? 24_000_000L : 50_000_000L) || sinceDraw > 1_000_000_000L;
		if (!need) return;
		boolean clicked = ui.click;
		dirty = hoverDirty = false;
		lastDraw = now;
		draw();
		drawNanos += System.nanoTime() - now;
		draws++;
		if (clicked) dirty = true; // show the result of the click on the next frame
	}

	static void draw() {
		look();
		ui.begin();
		wallpaper();
		// the notification lies above the app, so it gets the click first
		Note hit = banner != null && app != App.LOCK && app != App.CALL && ui.clicked(5, 17, 150, 28) ? banner : null;
		switch (app) {
			case LOCK -> lockScreen();
			case HOME -> home();
			case CALLS -> calls();
			case CONTACTS -> contacts();
			case MESSAGES -> messages();
			case CHAT -> chatScreen();
			case CAMERA -> camera();
			case ALBUM -> album();
			case PHOTO -> photoScreen();
			case SEND -> sendTo();
			case CLOCK -> clockApp();
			case SETTINGS -> settings();
			case CALL -> call();
			case ADD -> addFriend();
			case INSTA -> InstaUi.feed();
			case IPOST -> InstaUi.compose(photo);
			case ICOMMENTS -> InstaUi.comments();
			case IPROFILE -> InstaUi.profile();
			case SHADE -> shade();
			case DIAL -> dial();
			case GAMES -> GamesUi.hub();
			case GAME -> GamesUi.game();
			case DUELS -> GamesUi.duels();
			case BOARD -> GamesUi.board();
			case RANK -> GamesUi.rank();
		}
		ui.unclip();
		Fx.draw(ui);
		bar();
		status();
		heads();
		if (System.currentTimeMillis() < toastUntil) {
			double w = ui.width(toast, 2) + 18;
			ui.round(80 - w / 2, 276, w, 17, 8.5, 0xF2404249);
			ui.center(toast, 80, 282.2, 2, WHITE);
		}
		if (System.currentTimeMillis() < flashUntil) ui.rect(0, 0, 160, 320, 0xC0FFFFFF);
		ui.disc(80, 8, 3.1, 0xFF000000);
		ui.corners(13, 0xFF080809);
		if (hit != null) follow(hit);
		ui.end();
	}

	private static final int[][] SKIES = {{0xFF1B2A6B, 0xFFD65DB1, 0xFFFF9671, 0xFF4D8DFF}, {0xFF2B1055, 0xFF7597DE, 0xFFB06AF0, 0xFFF08AD0},
			{0xFF7A1F3D, 0xFFFFB347, 0xFFFF5E62, 0xFFFFD27A}, {0xFF0B486B, 0xFF3BB78F, 0xFF56CCF2, 0xFFB7F0AD}, {0xFF0B0D14, 0xFF27304A, 0xFF3A4468, 0xFF161B2B}, {0xFF03141B, 0xFF0B3B44, 0xFF0A2A33, 0xFF041A20}};
	private static BufferedImage sky;
	private static int skyNumber = -1;

	/** A soft picture of coloured light, painted once and then kept. */
	private static BufferedImage sky(int number) {
		if (number == skyNumber) return sky;
		int w = Ui.W * Ui.S, h = Ui.H * Ui.S;
		int[] c = SKIES[number];
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		java.awt.Graphics2D g = img.createGraphics();
		g.setPaint(new java.awt.GradientPaint(0, 0, new java.awt.Color(c[0]), w, h, new java.awt.Color(c[1])));
		g.fillRect(0, 0, w, h);
		double[][] blobs = {{0.95, 0.2, 0.75, 2}, {0.05, 0.62, 0.8, 3}, {0.8, 0.95, 0.7, 2}, {0.1, 0.05, 0.5, 1}};
		for (double[] b : blobs) {
			java.awt.Color full = new java.awt.Color(c[(int) b[3]]), none = new java.awt.Color(full.getRed(), full.getGreen(), full.getBlue(), 0);
			g.setPaint(new java.awt.RadialGradientPaint((float) (b[0] * w), (float) (b[1] * h), (float) (b[2] * w), new float[] {0, 1}, new java.awt.Color[] {full, none}));
			g.fillRect(0, 0, w, h);
		}
		if (number == SKULK) {
			g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
			g.setStroke(new java.awt.BasicStroke(3.6F));
			for (int i = 0; i < 9; i++) {
				g.setColor(new java.awt.Color(42, 216, 200, 90 - i * 9));
				int r = 110 + i * 100;
				g.drawOval(w / 2 - r, h + 30 - r, r * 2, r * 2);
			}
			java.util.Random r = new java.util.Random(7);
			g.setColor(new java.awt.Color(42, 216, 200, 120));
			for (int i = 0; i < 60; i++) g.fillRect(r.nextInt(80) * 6, r.nextInt(150) * 6, 4, 4);
		}
		g.dispose();
		sky = img;
		skyNumber = number;
		return img;
	}

	private static BufferedImage backdrop;
	private static Object backdropOf;

	/** Wallpaper and shadow over it as one picture, painted again only when something changes. */
	private static BufferedImage backdrop() {
		BufferedImage own = Store.settings.wallpaperPhoto.isEmpty() ? null : Store.photo(Store.settings.wallpaperPhoto);
		int number = Math.floorMod(Store.settings.wallpaper, walls()), shadow = app == App.SHADE ? 0xB0101116 : own != null ? 0x48000000 : 0x18000000;
		Object of = List.of(own == null ? number : System.identityHashCode(own), shadow);
		if (of.equals(backdropOf)) return backdrop;
		BufferedImage img = new BufferedImage(Ui.W * Ui.S, Ui.H * Ui.S, BufferedImage.TYPE_INT_RGB);
		java.awt.Graphics2D g = img.createGraphics();
		BufferedImage from = own != null ? own : sky(number);
		double s = Math.max(img.getWidth() / (double) from.getWidth(), img.getHeight() / (double) from.getHeight());
		int w = (int) Math.ceil(from.getWidth() * s), h = (int) Math.ceil(from.getHeight() * s);
		g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(from, (img.getWidth() - w) / 2, (img.getHeight() - h) / 2, w, h, null);
		g.setColor(new java.awt.Color(shadow, true));
		g.fillRect(0, 0, img.getWidth(), img.getHeight());
		g.dispose();
		backdrop = img;
		backdropOf = of;
		return img;
	}

	static void wallpaper() {
		if (app != App.LOCK && app != App.HOME && app != App.SHADE) {
			ui.rect(0, 0, 160, 320, BASE);
			return;
		}
		ui.image(backdrop());
		if (app != App.SHADE && Fx.winter()) Fx.snow(ui, 46, 0.8);
		if (app == App.LOCK) Fx.watcher(ui);
	}

	/** True where the picture behind is dark in both looks. */
	private static boolean onPicture() {
		return app == App.LOCK || app == App.HOME || app == App.SHADE || app == App.CAMERA || app == App.CALL;
	}

	static void status() {
		if (app == App.CAMERA) return;
		int ink = onPicture() ? WHITE : INK;
		if (CallClient.active() && app != App.CALL) {
			// green time during a call, as on every phone
			ui.round(7, 3.5, 36, 10, 5, GREEN);
			ui.icon("call", 13, 8.5, 1.8, WHITE);
			ui.text(CallClient.clock(), 18, 6.3, 2, WHITE);
			if (ui.clicked(4, 0, 42, 16)) {
				go(App.CALL);
				return;
			}
		} else if (app != App.LOCK) {
			ui.text(LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm")), 12, 6.3, 2.2, ink);
		}
		// signal: full with a friend connected, low while a call loses pictures
		int bars = CallClient.active() ? 4 - Link.pressure(CallClient.peer) : people().stream().anyMatch(Person::online) ? 4 : 1;
		for (int i = 0; i < 4; i++) ui.round(118 + i * 3, 9.6 - i * 1.4, 2, 1.8 + i * 1.4, 0.7, i < bars ? ink : ink & 0x50FFFFFF);
		ui.round(133.5, 5.6, 12, 6, 2, ink & 0x60FFFFFF);
		ui.round(134.2, 6.3, 9, 4.6, 1.4, ink);
		ui.round(146, 7.4, 1.2, 2.4, 0.6, ink & 0x60FFFFFF);
		if (Store.settings.silent) ui.icon("moon", 111, 8.4, 2, ink);
		if (app != App.LOCK && app != App.CALL && ui.clicked(0, 0, 160, 16)) {
			if (app == App.SHADE) {
				go(under);
			} else {
				under = app;
				go(App.SHADE);
			}
		}
	}

	/** The line at the bottom that leads home. */
	static void bar() {
		if (app == App.LOCK) return;
		boolean over = ui.hover(45, 303, 70, 17);
		ui.round(over ? 53 : 56, 311, over ? 54 : 48, 2.6, 1.3, onPicture() ? 0xE0FFFFFF : INK);
		if (ui.clicked(45, 303, 70, 17)) go(app == App.HOME ? App.LOCK : App.HOME);
	}

	/** The newest notification, over whatever is open. */
	private static void heads() {
		if (banner == null) return;
		long left = bannerUntil - System.currentTimeMillis();
		if (left <= 0 || app == App.LOCK || app == App.CALL) {
			banner = null;
			return;
		}
		double y = 17 - Math.max(0, Math.max(left - 4320, 180 - left)) / 180.0 * 46;
		ui.round(5, y + 1, 150, 28, 8, 0x40000000);
		card(banner, 5, y, 150);
	}

	private static boolean card(Note n, double x, double y, double w) {
		ui.round(x, y, w, 28, 8, 0xFF2A2C33);
		ui.app(x + 5, y + 5.5, 17, 17, 5, n.color);
		ui.icon(n.icon, x + 13.5, y + 14, 3.6, WHITE);
		ui.text(ui.trim(n.title, w - 34, 2.4), x + 27, y + 6.5, 2.4, WHITE);
		ui.text(ui.trim(n.body, w - 34, 2), x + 27, y + 17, 2, SOFT);
		return ui.clicked(x, y, w, 28);
	}

	/** Quick switches and all the notifications; opens from the line at the top. */
	private static void shade() {
		LocalDateTime now = LocalDateTime.now();
		ui.text(now.format(DateTimeFormatter.ofPattern("HH:mm")), 12, 24, 5, WHITE);
		ui.right(now.format(DateTimeFormatter.ofPattern("EEE d MMM")), 148, 29, 2.2, SOFT);
		Store.Settings s = Store.settings;
		boolean changed = false;
		if (toggle("moon", "silent", 10, 48, s.silent)) {
			s.silent = !s.silent;
			changed = true;
		}
		if (toggle("bell", "ringtone", 82, 48, s.ringtone)) {
			s.ringtone = !s.ringtone;
			changed = true;
		}
		if (toggle(s.light ? "sun" : "theme", "light", 10, 76, s.light)) {
			s.light = !s.light;
			changed = true;
		}
		if (toggle("gear", "all", 82, 76, false)) {
			go(App.SETTINGS);
			return;
		}
		if (changed) Store.saveSettings();
		if (notes.isEmpty()) {
			ui.center(tr("no_notes"), 80, 128, 2, SOFT);
			return;
		}
		ui.text(tr("notes"), 12, 112, 2.2, WHITE);
		ui.right(tr("clear"), 148, 112, 2.2, SOFT);
		if (ui.clicked(110, 107, 46, 14)) notes.clear();
		double y = 124;
		for (Note n : List.copyOf(notes)) {
			if (card(n, 6, y, 148)) {
				follow(n);
				return;
			}
			y += 31;
		}
	}

	private static boolean toggle(String icon, String key, double x, double y, boolean on) {
		ui.round(x, y, 68, 24, 9, on ? accent() : ui.hover(x, y, 68, 24) ? 0x60FFFFFF : 0x40FFFFFF);
		ui.icon(icon, x + 13, y + 12, 3.6, WHITE);
		List<String> name = ui.wrap(tr("set." + key), 42, 2);
		for (int i = 0; i < Math.min(2, name.size()); i++) ui.text(name.get(i), x + 24, y + (name.size() > 1 ? 5.4 : 9.6) + i * 8, 2, WHITE);
		return ui.clicked(x, y, 68, 24);
	}

	static void title(String text, boolean back) {
		if (back) {
			ui.icon("back", 13, 30, 3.4, accent());
			if (ui.clicked(4, 18, 20, 24)) back();
		}
		ui.text(ui.trim(text, 100, 4), back ? 23 : 12, 25.4, 4, INK);
	}

	/** Starts a scrolling list and returns its first y. */
	static double list(double top, double bottom, double content) {
		scroll = Math.clamp(scroll - ui.wheel * 14, 0, Math.max(0, content - (bottom - top)));
		ui.clip(0, top, 160, bottom - top);
		return top - scroll;
	}

	/** The face of a Minecraft account. */
	static void face(UUID player, double x, double y, double size) {
		ui.quad(Friends.skin(player == null ? new UUID(0, 0) : player).body().texturePath(), x, y, size, size, 8 / 64F, 8 / 64F, 16 / 64F, 16 / 64F);
	}

	/** The face of a contact. */
	static void friendFace(UUID id, double x, double y, double size) {
		Store.Contact c = Store.contact(id);
		face(c == null ? null : c.game, x, y, size);
	}

	static List<Person> people() {
		List<Person> out = new ArrayList<>();
		Store.book.contacts.forEach((k, c) -> out.add(new Person(UUID.fromString(k), c.name, Link.online(UUID.fromString(k)))));
		out.sort((a, b) -> a.online != b.online ? (a.online ? -1 : 1) : a.name.compareToIgnoreCase(b.name));
		return out;
	}

	static boolean button(String text, double cx, double cy, double w, int back) {
		boolean over = ui.hover(cx - w / 2, cy - 9, w, 18);
		ui.round(cx - w / 2 - (over ? 1 : 0), cy - 9, w + (over ? 2 : 0), 18, 9, back);
		ui.center(ui.trim(text, w - 6, 2), cx, cy - 2.5, 2, 0xFFFFFFFF);
		return ui.clicked(cx - w / 2, cy - 9, w, 18);
	}

	static String when(long time) {
		LocalDateTime t = LocalDateTime.ofInstant(Instant.ofEpochMilli(time), ZoneId.systemDefault());
		return t.format(DateTimeFormatter.ofPattern(t.toLocalDate().equals(LocalDate.now()) ? "HH:mm" : "dd/MM"));
	}

	static void empty(String key) {
		ui.center(tr(key), 80, 150, 2, DIM);
	}

	// ---- apps ----

	static void lockScreen() {
		LocalDateTime now = LocalDateTime.now();
		ui.icon("lock", 80, 26, 3, WHITE);
		ui.center(now.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)), 80, 42, 2.2, WHITE);
		ui.center(now.format(DateTimeFormatter.ofPattern("HH:mm")), 80, 56, 14, WHITE);
		double y = 110;
		for (Note n : List.copyOf(notes)) {
			if (card(n, 8, y, 144)) {
				follow(n);
				return;
			}
			y += 31;
		}
		if (ui.roundButton("games", 24, 292, 12, GLASS, WHITE)) {
			go(App.GAMES);
			return;
		}
		if (ui.roundButton("camera", 136, 292, 12, GLASS, WHITE)) {
			go(App.CAMERA);
			return;
		}
		ui.center(tr("unlock"), 80, 290, 2, WHITE);
		if (ui.clicked(0, 0, 160, 320)) go(App.HOME);
	}

	private static void apps(double[] x, double[] y) {
		if (tile("people", "contacts", x[0], y[0], 0xFF8E6BE8, 0)) go(App.CONTACTS);
		else if (tile("album", "album", x[1], y[0], 0xFFF08A24, 0)) go(App.ALBUM);
		else if (tile("clock", "clock", x[2], y[0], 0xFF3A3C44, 0)) go(App.CLOCK);
		else if (tile("gear", "settings", x[3], y[0], 0xFF7A7D87, 0)) go(App.SETTINGS);
		else if (tile("plus", "add", x[0], y[1], 0xFF2BA7A0, 0)) go(App.ADD);
		else if (tile("games", "games", x[1], y[1], 0xFF5557E0, Games.waiting())) go(App.GAMES);
		else if (tile("batixven", "batixven", x[2], y[1], WHITE, 0)) net.minecraft.util.Util.getPlatform().openUri(CHANNEL);
	}

	/** Opens in the browser of the player. */
	private static final String CHANNEL = "https://youtube.com/@batixven?si=urFfsVhp5pOcQgRO";
	/** Apps before the games on the home screen. */
	private static final int APPS = 7;

	private static int page;
	private static double swipe = -1;

	static void home() {
		// the day outside and the day in the world
		ui.round(8, 20, 144, 42, 10, 0x50101116);
		LocalDateTime now = LocalDateTime.now();
		ui.text(now.format(DateTimeFormatter.ofPattern("HH:mm")), 17, 29, 7, WHITE);
		ui.text(ui.trim(now.format(DateTimeFormatter.ofPattern("EEEE d MMMM")), 72, 2), 17, 51, 2, SOFT);
		Minecraft mc = Minecraft.getInstance();
		if (mc.level != null) {
			long t = mc.level.getDayTime(), hour = (t / 1000 + 6) % 24;
			boolean day = hour >= 6 && hour < 18;
			ui.icon(day ? "sun" : "moon", 137, 34, 5, day ? 0xFFFFD35A : 0xFFC9D4FF);
			ui.right(String.format("%02d:%02d", hour, t % 1000 * 60 / 1000), 126, 31.6, 2.6, WHITE);
			ui.right(tr("day", t / 24000 + 1), 144, 51, 2, SOFT);
		}
		int unread = Store.book.contacts.values().stream().mapToInt(c -> c.unread).sum();
		double[] x = {25, 61.7, 98.3, 135}, y = {83, 124, 165, 206};
		int pages = (Games.ALL.length + APPS + 15) / 16;
		page = Math.clamp(page - (int) Math.signum(ui.wheel), 0, pages - 1);
		if (page == 0) apps(x, y);
		if (app != App.HOME) return;
		for (int i = 0; i < Games.ALL.length; i++) {
			int at = i + APPS - page * 16;
			if (at < 0 || at > 15) continue;
			String g = Games.ALL[i];
			if (tile(g, "game." + g, x[at % 4], y[at / 4], GamesUi.color(g), 0)) GamesUi.open(g);
		}
		for (int i = 0; i < pages; i++) {
			double cx = 80 + (i - (pages - 1) / 2.0) * 8;
			ui.disc(cx, 240, i == page ? 1.8 : 1.4, i == page ? WHITE : 0x80FFFFFF);
		}
		// the dots, or a swipe that starts between the apps
		if (ui.clicked(50, 234, 60, 13)) page = (page + 1) % pages;
		else if (ui.click && ui.mouseY > 62 && ui.mouseY < 234) swipe = ui.mouseX;
		if (ui.release && swipe >= 0) {
			if (Math.abs(ui.mouseX - swipe) > 12) page = Math.clamp(page + (ui.mouseX < swipe ? 1 : -1), 0, pages - 1);
			swipe = -1;
		}
		ui.round(6, 252, 148, 46, 14, 0x48FFFFFF);
		if (tile("call", null, x[0], 275, 0xFF30B457, Store.book.missedCalls)) go(App.CALLS);
		else if (tile("message", null, x[1], 275, 0xFF1F86F5, unread)) go(App.MESSAGES);
		else if (tile("camera", null, x[2], 275, 0xFF3A3C44, 0)) go(App.CAMERA);
		else if (tile("insta", null, x[3], 275, 0xFFD6457A, 0)) go(App.INSTA);
	}

	/** An app on the home screen; without a name in the dock. */
	static boolean tile(String icon, String name, double cx, double cy, int color, int badge) {
		if (Fx.party()) {
			double t = System.currentTimeMillis() / 130.0;
			cy += Math.sin(t + cx * 0.07) * 3;
			color = java.awt.Color.HSBtoRGB((float) ((System.currentTimeMillis() % 3000) / 3000.0 + cx / 160 + cy / 320), 0.65F, 0.9F);
		}
		double r = ui.hover(cx - 17, cy - 15, 34, name == null ? 30 : 39) ? 14.5 : 13.5;
		BufferedImage face = icon.equals("batixven") ? Pictures.own("app/batixven") : null;
		if (face != null) ui.app(icon, face, cx - r, cy - r, r * 2, r * 0.5);
		else {
			ui.app(cx - r, cy - r, r * 2, r * 2, r * 0.5, color);
			ui.icon(icon, cx, cy, r * 0.42, WHITE);
		}
		if (name != null) {
			String s = tr("app." + name);
			double size = Math.min(1.9, 1.9 * 36 / ui.width(s, 1.9));
			ui.center(s, cx, cy + 17.6, size, WHITE);
		}
		if (badge > 0) {
			ui.disc(cx + 12, cy - 12, 5.6, RED);
			ui.center(badge > 9 ? "9+" : "" + badge, cx + 12, cy - 14.3, 2, WHITE);
		}
		return ui.clicked(cx - 17, cy - 15, 34, name == null ? 30 : 39);
	}

	static void calls() {
		title(tr("app.calls"), true);
		if (ui.roundButton("dial", 144, 30, 9, GREEN, WHITE)) {
			go(App.DIAL);
			return;
		}
		List<Store.CallEntry> all = List.copyOf(Store.book.calls);
		if (all.isEmpty()) empty("no_calls");
		double y = list(43, 298, all.size() * 30);
		for (Store.CallEntry e : all) {
			if (y > 13 && y < 298) {
				UUID id = UUID.fromString(e.id);
				friendFace(id, 8, y + 6, 18);
				ui.text(ui.trim(e.name, 70, 3), 32, y + 6, 3, e.missed ? RED : INK);
				ui.icon(e.outgoing ? "out" : "in", 35, y + 21, 1, e.missed ? RED : DIM);
				String info = e.missed ? tr("missed") : e.seconds == 0 ? tr(e.outgoing ? "unanswered" : "refused") : e.seconds < 60 ? e.seconds + " s" : e.seconds / 60 + " min";
				ui.text(ui.trim(when(e.time) + " " + info, 65, 2), 40, y + 18, 2, DIM);
				if (ui.roundButton("message", 116, y + 15, 9, PANEL, accent())) chat(id);
				if (ui.roundButton(e.video ? "video" : "call", 142, y + 15, 10, GREEN, WHITE)) CallClient.dial(id, e.video);
				ui.rect(32, y + 29.5, 120, 0.4, LINE);
			}
			y += 30;
		}
	}

	private static String number = "";
	private static final String[] KEYS = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"}, LETTERS = {"", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ", "", "", ""};

	/** The keys of the letters of a name, as on old phones. */
	private static String digits(String name) {
		StringBuilder b = new StringBuilder();
		for (char c : name.toUpperCase(java.util.Locale.ROOT).toCharArray()) {
			if (Character.isDigit(c)) b.append(c);
			else for (int i = 0; i < LETTERS.length; i++) if (LETTERS[i].indexOf(c) >= 0) b.append(KEYS[i]);
		}
		return b.toString();
	}

	/** Finds friends by writing their name on the keys. */
	private static void dial() {
		title(tr("dial"), true);
		String shown = number;
		while (ui.width(shown, 5.4) > 140) shown = shown.substring(1);
		if (number.isEmpty()) ui.center(tr("dial.hint"), 80, 55, 2, DIM);
		else ui.center(shown, 80, 50, 5.4, INK);
		List<Person> found = matching();
		for (int i = 0; i < Math.min(2, found.size()); i++) {
			Person p = found.get(i);
			double y = 72 + i * 17;
			if (ui.hover(14, y, 132, 16)) ui.round(14, y, 132, 16, 5, HOVER);
			friendFace(p.id, 20, y + 2, 12);
			ui.text(ui.trim(p.name, 80, 2.4), 38, y + 5.2, 2.4, INK);
			ui.disc(138, y + 8, 2, p.online ? GREEN : DIM);
			if (ui.clicked(14, y, 132, 16)) CallClient.dial(p.id, false);
		}
		for (int i = 0; i < 12; i++) {
			double cx = 40 + i % 3 * 40, cy = 124 + i / 3 * 36;
			ui.disc(cx, cy, ui.hover(cx - 15, cy - 15, 30, 30) ? 16 : 15, FIELD);
			ui.center(KEYS[i], cx, cy - (LETTERS[i].isEmpty() ? 4 : 7), 4, INK);
			if (!LETTERS[i].isEmpty()) ui.center(LETTERS[i], cx, cy + 5, 1.6, DIM);
			if (ui.clicked(cx - 16, cy - 16, 32, 32)) press(KEYS[i]);
		}
		if (ui.roundButton("call", 80, 272, 16, GREEN, WHITE)) callNumber();
		if (!number.isEmpty() && ui.roundButton("back", 120, 272, 10, BASE, INK)) number = number.substring(0, number.length() - 1);
	}

	private static List<Person> matching() {
		return number.length() < 2 ? List.of() : people().stream().filter(p -> digits(p.name).contains(number)).toList();
	}

	private static void press(String key) {
		if (number.length() < 20) number += key;
		int i = List.of(KEYS).indexOf(key);
		CallClient.play(SoundEvents.NOTE_BLOCK_BIT.value(), 0.7F + i * 0.08F);
		dirty();
	}

	private static void callNumber() {
		String n = number;
		if (n.isEmpty()) return;
		List<Person> found = matching();
		if (Fx.number(n)) number = "";
		else if (!found.isEmpty()) CallClient.dial(found.getFirst().id, false);
		else toast(tr("dial.unknown"));
	}

	static void contacts() {
		title(tr("app.contacts"), true);
		if (ui.roundButton("plus", 145, 30, 9, GREEN, WHITE)) {
			go(App.ADD);
			return;
		}
		if (ui.roundButton("trash", 122, 30, 9, managing ? RED : PANEL, INK)) managing = !managing;
		List<Person> all = people();
		if (all.isEmpty()) empty("nobody");
		double y = list(43, 298, all.size() * 32);
		for (Person p : all) {
			if (y > 11 && y < 298) {
				friendFace(p.id, 8, y + 6, 20);
				ui.text(ui.trim(p.name, 50, 3), 33, y + 7, 3, INK);
				ui.disc(34.5, y + 21.5, 1.8, p.online ? GREEN : DIM);
				ui.text(tr(p.online ? "online" : "offline"), 38, y + 19, 2, DIM);
				if (managing) {
					if (ui.roundButton("trash", 142, y + 16, 9, p.id.equals(removing) ? RED : PANEL, INK)) {
						if (p.id.equals(removing)) Friends.remove(p.id);
						else toast(tr("press_again"));
						removing = p.id;
					}
				} else if (ui.roundButton("message", p.online ? 96 : 142, y + 16, 9, PANEL, accent())) {
					ui.unclip();
					chat(p.id);
					return;
				}
				if (p.online && !managing) {
					if (ui.roundButton("call", 119, y + 16, 9, GREEN, WHITE)) CallClient.dial(p.id, false);
					if (ui.roundButton("video", 142, y + 16, 9, GREEN, WHITE)) CallClient.dial(p.id, true);
				}
				ui.rect(33, y + 31.5, 120, 0.4, LINE);
			}
			y += 32;
		}
	}

	private static void addFriend() {
		title(tr("app.add"), true);
		Friends.open();
		Link.prepareCode();
		double y = 50;
		ui.round(8, y, 144, 88, 6, PANEL);
		y += 7;
		for (String s : ui.wrap(tr("add.step1"), 130, 2)) {
			ui.text(s, 15, y, 2, INK);
			y += 9;
		}
		boolean ready = Link.reachable(), late = Link.started() && System.currentTimeMillis() - appSince > 6000;
		if (button(tr("add.copy"), 80, 106, 100, ready || late ? GREEN : FIELD) && (ready || late)) {
			Minecraft.getInstance().keyboardHandler.setClipboard(Link.code(Minecraft.getInstance().getUser().getName()));
			toast(tr("add.copied"));
		}
		ui.center(tr(ready ? "add.ready" : late ? "add.local" : "add.looking"), 80, 123, 2, ready ? GREEN : DIM);
		ui.round(8, 144, 144, 64, 6, PANEL);
		y = 151;
		for (String s : ui.wrap(tr("add.step2"), 130, 2)) {
			ui.text(s, 15, y, 2, INK);
			y += 9;
		}
		if (button(tr("add.paste"), 80, 193, 100, accent())) Friends.paste(Minecraft.getInstance().keyboardHandler.getClipboard());
		y = 218;
		for (String s : ui.wrap(tr("add.warning"), 140, 2)) {
			ui.center(s, 80, y, 2, Store.settings.light ? 0xFFB05A00 : 0xFFF0B060);
			y += 9;
		}
	}

	static void messages() {
		title(tr("app.messages"), true);
		List<Person> all = people();
		all.sort((a, b) -> Long.compare(lastTime(b.id), lastTime(a.id)));
		if (all.isEmpty()) empty("nobody");
		double y = list(43, 298, all.size() * 34);
		for (Person p : all) {
			if (y > 9 && y < 298) {
				Store.Contact c = Store.contact(p.id);
				if (ui.hover(0, y, 160, 34)) ui.rect(0, y, 160, 34, HOVER);
				friendFace(p.id, 8, y + 7, 20);
				ui.text(ui.trim(p.name, 84, 3), 34, y + 8, 3, INK);
				String last = tr("write_first");
				if (c != null && !c.messages.isEmpty()) {
					Store.Message m = c.messages.getLast();
					last = m.photo.isEmpty() ? m.text : tr("a_photo");
					ui.right(when(m.time), 153, y + 9, 2, DIM);
				}
				ui.text(ui.trim(last, 104, 2), 34, y + 21, 2, DIM);
				if (c != null && c.unread > 0) {
					ui.disc(147, y + 23, 5.5, accent());
					ui.center("" + Math.min(c.unread, 9), 147, y + 20.7, 2, WHITE);
				}
				if (ui.clicked(0, y, 160, 34)) {
					ui.unclip();
					chat(p.id);
					return;
				}
				ui.rect(34, y + 33.5, 120, 0.4, LINE);
			}
			y += 34;
		}
	}

	static long lastTime(UUID id) {
		Store.Contact c = Store.contact(id);
		return c == null || c.messages.isEmpty() ? 0 : c.messages.getLast().time;
	}

	static void chatScreen() {
		Store.Contact c = chatWith == null ? null : Store.contact(chatWith);
		if (c == null) {
			go(App.MESSAGES);
			return;
		}
		UUID with = chatWith;
		String who = c.name;
		boolean online = Link.online(with);
		title("", true);
		friendFace(with, 24, 23, 15);
		ui.text(ui.trim(who, 62, 3), 43, 27, 3, INK);
		if (online) {
			if (ui.roundButton("call", 122, 30, 8, GREEN, WHITE)) CallClient.dial(with, false);
			if (ui.roundButton("video", 143, 30, 8, GREEN, WHITE)) CallClient.dial(with, true);
		}

		// newest at the bottom; scrolling goes back in time
		double total = 6;
		for (Store.Message m : c.messages) total += height(m);
		scroll = Math.clamp(scroll + ui.wheel * 16, 0, Math.max(0, total - 230));
		ui.clip(0, 43, 160, 230);
		double y = total < 230 ? 47 : 273 - total + scroll + 4;
		for (Store.Message m : List.copyOf(c.messages)) {
			double h = height(m);
			if (y + h > 43 && y < 273) bubble(m, y, h);
			y += h;
		}
		ui.unclip();
		ui.rect(0, 273, 160, 47, BASE);
		if (ui.roundButton("album", 14, 287, 9, PANEL, accent())) {
			pickForChat = true;
			go(App.ALBUM);
			return;
		}
		ui.round(27, 279, 106, 16, 8, FIELD);
		String shown = input.toString();
		while (ui.width(shown, 2) > 94) shown = shown.substring(shown.offsetByCodePoints(0, 1));
		boolean blink = System.currentTimeMillis() / 500 % 2 == 0;
		ui.text(shown.isEmpty() ? tr("write") : shown, 33, 284, 2, shown.isEmpty() ? DIM : INK);
		if (blink) ui.rect(33 + (shown.isEmpty() ? 0 : ui.width(shown, 2)), 283, 0.7, 7, accent());
		if (ui.roundButton("send", 146, 287, 10, accent(), WHITE)) sendText();
	}

	static double height(Store.Message m) {
		return (m.photo.isEmpty() ? 0 : 82) + (m.text.isEmpty() ? 0 : ui.wrap(m.text, 104, 2).size() * 8 + 8) + 11;
	}

	static void bubble(Store.Message m, double y, double h) {
		List<String> lines = m.text.isEmpty() ? List.of() : ui.wrap(m.text, 104, 2);
		double w = lines.stream().mapToDouble(s -> ui.width(s, 2)).max().orElse(0) + 14;
		double top = y;
		if (!m.photo.isEmpty()) {
			double x = m.mine ? 92 : 8;
			BufferedImage img = Store.photo(m.photo);
			ui.round(x - 1, y - 1, 62, 82, 3, m.mine ? accent() : FIELD);
			if (img != null) ui.picture(img, x, y, 60, 80);
			else ui.icon("album", x + 30, y + 40, 4, DIM);
			if (ui.clicked(x, y, 60, 80) && img != null) {
				photo = m.photo;
				photoBack = App.CHAT;
				pickForChat = false;
				go(App.PHOTO);
			}
			y += 82;
		}
		if (!lines.isEmpty()) {
			double x = m.mine ? 152 - w : 8;
			ui.round(x, y, w, lines.size() * 8 + 6, 5, m.mine ? accent() : FIELD);
			for (int i = 0; i < lines.size(); i++) ui.text(lines.get(i), x + 7, y + 4.5 + i * 8, 2, m.mine ? WHITE : INK);
		}
		String foot = when(m.time) + (m.mine ? " " + tr("sent." + m.status) : "");
		if (m.mine) ui.right(foot, 152, top + h - 9, 2, m.status == 2 ? RED : DIM);
		else ui.text(foot, 9, top + h - 9, 2, DIM);
	}

	static void setZoom(float z) {
		zoom = Math.clamp(z, 0.5F, 10F);
		dirty();
	}

	static void shutter() {
		if (shotAt == 0) shotAt = System.currentTimeMillis() + timer * 1000L;
		dirty();
	}

	static void camera() {
		ui.rect(0, 0, 160, 320, 0xFF000000);
		if (Lens.readyW > 0) ui.live(Lens.TEXTURE, Lens.readyW, Lens.readyH, true, mode == 1, 0, 26, 160, 213);
		if (Store.settings.grid) {
			for (int i = 1; i < 3; i++) {
				ui.rect(160 * i / 3.0, 26, 0.4, 213, 0x60FFFFFF);
				ui.rect(0, 26 + 71 * i, 160, 0.4, 0x60FFFFFF);
			}
		}
		if (option("bolt", 16, flash)) flash = !flash;
		if (option("moon", 48, Lens.night)) Lens.night = !Lens.night;
		if (option("timer", 80, timer > 0)) timer = timer == 0 ? 3 : timer == 3 ? 10 : 0;
		if (timer > 0) ui.text("" + timer, 89, 11, 2, accent());
		if (option("grid", 112, Store.settings.grid)) {
			Store.settings.grid = !Store.settings.grid;
			Store.saveSettings();
		}
		if (option("spark", 144, Lens.filter > 0)) {
			Lens.filter = (Lens.filter + 1) % FILTERS.length;
			toast(tr("filter." + FILTERS[Lens.filter]));
		}

		// vertical zoom scale on the right edge
		ui.round(141, 88, 15, 90, 7, 0x70000000);
		float[] stops = {10, 3, 1, 0.5F};
		for (int i = 0; i < 4; i++) {
			double y = 98 + i * 23;
			boolean on = Math.abs(zoom - stops[i]) < 0.05;
			ui.center(i == 3 ? ".5" : "" + (int) stops[i], 148.5, y - 2, 2, on ? accent() : WHITE);
			if (ui.clicked(141, y - 10, 15, 22)) setZoom(stops[i]);
		}
		if (Math.abs(zoom - 1) > 0.04) {
			ui.round(66, 222, 28, 12, 6, 0x90000000);
			ui.center(String.format(java.util.Locale.ROOT, "%.1fx", zoom), 80, 225.5, 2, accent());
		}

		for (int i = 0; i < MODES.length; i++) {
			double cx = 30 + i * 50;
			ui.center(tr("mode." + MODES[i]), cx, 246, 2, i == mode ? accent() : WHITE);
			if (i == mode) ui.disc(cx, 256, 1.4, accent());
			if (ui.clicked(cx - 24, 241, 48, 16)) {
				mode = i;
				zoom = 1;
			}
		}

		long left = shotAt - System.currentTimeMillis();
		if (shotAt > 0 && left > 0) {
			ui.center("" + (left / 1000 + 1), 80, 110, 18, 0xE0FFFFFF);
		} else if (shotAt > 0) {
			shotAt = 0;
			boolean mirror = mode == 1;
			if (flash) flashUntil = System.currentTimeMillis() + 120;
			CallClient.play(SoundEvents.SPYGLASS_USE, 1.6F);
			Lens.shoot(flash, img -> {
				String name = Store.savePhoto(img, "echo_", 0.92F);
				toast(tr("saved"));
				photo = name;
			});
		}
		boolean over = ui.hover(62, 262, 36, 36);
		ui.ring(80, 280, 17, 1.6, WHITE);
		ui.disc(80, 280, over ? 12.5 : 14, WHITE);
		if (ui.clicked(62, 262, 36, 36)) shutter();
		if (!Store.album().isEmpty()) {
			BufferedImage last = Store.photo(Store.album().getFirst());
			if (last != null) ui.picture(last, 16, 268, 24, 24);
		}
		ui.outline(16, 268, 24, 24, 2, WHITE);
		if (ui.clicked(16, 268, 24, 24)) {
			pickForChat = false;
			go(App.ALBUM);
			return;
		}
		if (ui.roundButton("flip", 132, 280, 12, 0xFF303238, WHITE)) mode = mode == 1 ? 0 : 1;
	}

	static boolean option(String icon, double cx, boolean on) {
		ui.icon(icon, cx, 13, 3, on ? accent() : WHITE);
		return ui.clicked(cx - 14, 3, 28, 20);
	}

	static void album() {
		title(tr(pickForChat || pickForInsta ? "choose_photo" : "app.album"), true);
		List<String> all = List.copyOf(Store.album());
		if (all.isEmpty()) empty("no_photos");
		int rows = (all.size() + 2) / 3;
		double y0 = list(43, 298, rows * 53 + 4);
		for (int i = 0; i < all.size(); i++) {
			double x = 2 + i % 3 * 52.5, y = y0 + 3 + i / 3 * 53;
			if (y < -10 || y > 298) continue;
			BufferedImage img = Store.photo(all.get(i));
			ui.rect(x, y, 51, 51, FIELD);
			if (img != null) ui.picture(img, x, y, 51, 51);
			if (ui.hover(x, y, 51, 51)) ui.outline(x, y, 50.5, 50.5, 1, accent());
			if (ui.clicked(x, y, 51, 51) && img != null) {
				ui.unclip();
				if (pickForInsta) {
					pickForInsta = false;
					photo = all.get(i);
					go(App.IPOST);
				} else if (pickForChat && chatWith != null) {
					pickForChat = false;
					go(App.CHAT);
					post(chatWith, "", all.get(i));
				} else {
					photo = all.get(i);
					photoBack = App.ALBUM;
					go(App.PHOTO);
				}
				return;
			}
		}
	}

	static void photoScreen() {
		title(tr("photo"), true);
		BufferedImage img = Store.photo(photo);
		if (img == null) {
			empty("photo_loading");
			return;
		}
		double s = Math.min(156.0 / img.getWidth(), 208.0 / img.getHeight()), w = img.getWidth() * s, h = img.getHeight() * s;
		ui.picture(img, 80 - w / 2, 48 + (208 - h) / 2, w, h);
		boolean received = photo.startsWith("in_");
		if (Insta.joined() && !received && ui.roundButton("insta", 145, 30, 9, 0xFFB8476B, 0xFFFFFFFF)) {
			go(App.IPOST);
			return;
		}
		if (ui.roundButton("send", 30, 278, 13, accent(), WHITE)) {
			go(App.SEND);
			return;
		}
		if (ui.roundButton("wall", 80, 278, 13, PANEL, INK)) {
			Store.settings.wallpaperPhoto = photo;
			Store.saveSettings();
			toast(tr("wallpaper_set"));
		}
		if (received) {
			if (ui.roundButton("album", 130, 278, 13, PANEL, INK)) {
				Store.savePhoto(img, "echo_", 0.92F);
				toast(tr("saved"));
			}
		} else if (ui.roundButton("trash", 130, 278, 13, deleteAsked ? RED : PANEL, INK)) {
			if (deleteAsked) {
				Store.deletePhoto(photo);
				go(App.ALBUM);
			} else {
				deleteAsked = true;
				toast(tr("press_again"));
			}
		}
	}

	static void sendTo() {
		title(tr("send_to"), true);
		List<Person> all = people();
		if (all.isEmpty()) empty("nobody");
		double y = list(43, 298, all.size() * 28);
		for (Person p : all) {
			if (y > 15 && y < 298) {
				if (ui.hover(0, y, 160, 28)) ui.rect(0, y, 160, 28, HOVER);
				friendFace(p.id, 10, y + 6, 16);
				ui.text(ui.trim(p.name, 90, 3), 34, y + 10, 3, INK);
				ui.icon("send", 146, y + 14, 2, accent());
				if (ui.clicked(0, y, 160, 28)) {
					ui.unclip();
					post(p.id, "", photo);
					go(App.PHOTO);
					toast(tr("sent_to", p.name));
					return;
				}
			}
			y += 28;
		}
	}

	static void clockApp() {
		title(tr("app.clock"), true);
		Minecraft mc = Minecraft.getInstance();
		long t = mc.level == null ? 0 : Math.floorMod(mc.level.getDayTime(), 24000L);
		double hour = (t / 1000.0 + 6) % 24;
		boolean day = hour >= 6 && hour < 18;
		ui.ring(80, 108, 46, 2, FIELD);
		for (int i = 0; i < 12; i++) {
			double a = i * Math.PI / 6;
			ui.disc(80 + Math.sin(a) * 39, 108 - Math.cos(a) * 39, i % 3 == 0 ? 2 : 1.1, i % 3 == 0 ? accent() : DIM);
		}
		double ha = hour / 12 * Math.PI * 2, ma = hour % 1 * Math.PI * 2;
		ui.line(80, 108, 80 + Math.sin(ha) * 20, 108 - Math.cos(ha) * 20, 3, INK);
		ui.line(80, 108, 80 + Math.sin(ma) * 31, 108 - Math.cos(ma) * 31, 1.6, accent());
		ui.disc(80, 108, 3, INK);
		ui.center(String.format("%02d:%02d", (int) hour, (int) (hour % 1 * 60)), 80, 164, 6, INK);
		ui.center(tr(day ? "daytime" : "nighttime"), 80, 183, 2, DIM);

		ui.round(10, 200, 140, 82, 8, PANEL);
		ui.center(tr("stopwatch"), 80, 207, 2, DIM);
		long ms = watchHeld + (watchRuns ? System.currentTimeMillis() - watchStart : 0);
		ui.center(String.format("%02d:%02d.%d", ms / 60000, ms / 1000 % 60, ms / 100 % 10), 80, 220, 6, INK);
		ui.round(20, 252, 56, 18, 9, watchRuns ? RED : GREEN);
		ui.center(tr(watchRuns ? "stop" : "start"), 48, 258.5, 2, 0xFFFFFFFF);
		if (ui.clicked(20, 252, 56, 18)) {
			if (watchRuns) watchHeld = ms;
			else watchStart = System.currentTimeMillis();
			watchRuns = !watchRuns;
		}
		ui.round(84, 252, 56, 18, 9, FIELD);
		ui.center(tr("reset"), 112, 258.5, 2, INK);
		if (ui.clicked(84, 252, 56, 18)) {
			watchRuns = false;
			watchHeld = 0;
		}
	}

	static void settings() {
		title(tr("app.settings"), true);
		Store.Settings s = Store.settings;
		boolean changed = false;
		ui.round(8, 46, 144, 7 * 29, 10, PANEL);
		if (row(0, "wall", 0xFF2BA7A0, "wallpaper", s.wallpaperPhoto.isEmpty() ? tr("wall." + Math.floorMod(s.wallpaper, walls())) : tr("photo"))) {
			if (!s.wallpaperPhoto.isEmpty()) s.wallpaperPhoto = "";
			else s.wallpaper = (Math.floorMod(s.wallpaper, walls()) + 1) % walls();
			changed = true;
		}
		if (row(1, "theme", 0xFF3A3C44, "look", tr(s.light ? "look.light" : "look.dark"))) {
			s.light = !s.light;
			changed = true;
		}
		if (row(2, "spark", accent(), "accent", tr("accent." + Math.floorMod(s.accent, accents())))) {
			s.accent = (Math.floorMod(s.accent, accents()) + 1) % accents();
			changed = true;
		}
		if (row(3, "bell", RED, "ringtone", tr(s.ringtone ? "on" : "off"))) {
			s.ringtone = !s.ringtone;
			changed = true;
		}
		if (row(4, "moon", 0xFF5557E0, "silent", tr(s.silent ? "on" : "off"))) {
			s.silent = !s.silent;
			changed = true;
		}
		if (row(5, "video", GREEN, "quality", tr("quality." + Math.clamp(s.quality, 0, 2)))) {
			s.quality = (s.quality + 1) % 3;
			changed = true;
		}
		if (row(6, "snow", 0xFF58A9F0, "seasons", tr(s.seasons ? "on" : "off"))) {
			s.seasons = !s.seasons;
			changed = true;
		}
		if (changed) Store.saveSettings();
		ui.center("Resurgence Phone " + VERSION, 80, 260, 2.2, INK);
		ui.center(tr("private_note"), 80, 271, 2, DIM);
		if (!s.secrets.isEmpty()) ui.center(tr("secret.found", s.secrets.size(), Fx.SECRETS.size()), 80, 282, 2, 0xFFE0A21B);
		if (ui.clicked(20, 254, 120, 14) && !Fx.has("builder")) {
			taps++;
			if (taps >= 7) {
				s.wallpaper = SKULK;
				s.wallpaperPhoto = "";
				Fx.found("builder");
				toast(tr("builder"));
			} else if (taps >= 3) {
				toast(tr("builder.steps", 7 - taps));
			}
		}
	}

	private static int taps;
	private static final String VERSION = net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer(dev.resurgence.phone.ResurgencePhone.ID)
			.map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("");

	static boolean row(int i, String icon, int color, String key, String value) {
		double y = 46 + i * 29;
		if (ui.hover(8, y, 144, 29)) ui.round(9, y + 1, 142, 27, 9, HOVER);
		ui.app(15, y + 6.5, 16, 16, 5, color);
		ui.icon(icon, 23, y + 14.5, 3.4, WHITE);
		ui.text(tr("set." + key), 38, y + 7, 2.2, INK);
		ui.text(ui.trim(value, 96, 2), 38, y + 17.4, 2, DIM);
		ui.icon("right", 143, y + 14.5, 2, DIM);
		if (i > 0) ui.rect(38, y, 108, 0.4, LINE);
		return ui.clicked(8, y, 144, 29);
	}

	static void call() {
		if (!CallClient.active()) {
			go(App.HOME);
			return;
		}
		boolean incoming = CallClient.state == CallClient.State.INCOMING, connected = CallClient.state == CallClient.State.CONNECTED;
		boolean mine = CallClient.camera && Lens.readyW > 0 && Lens.wanted;
		boolean theirs = connected && CallClient.peerCamera && CallClient.videoW > 0;
		if (theirs) {
			ui.live(CallClient.VIDEO, CallClient.videoW, CallClient.videoH, false, false, 0, 0, 160, 320);
		} else if (mine && !connected) {
			ui.live(Lens.TEXTURE, Lens.readyW, Lens.readyH, true, Lens.front, 0, 0, 160, 320);
		} else {
			ui.gradient(0, 0, 160, 320, 0xFF14161D, 0xFF39405A);
			double phase = System.currentTimeMillis() % 1600 / 1600.0;
			if (!connected) for (int i = 0; i < 3; i++) {
				double r = 30 + (phase + i) / 3 * 60;
				ui.ring(80, 140, r, 1.5, (int) (0x90 * (1 - (r - 30) / 60)) << 24 | accent() & 0xFFFFFF);
			}
			friendFace(CallClient.peer, 56, 116, 48);
		}
		ui.gradient(0, 0, 160, 60, 0xB0000000, 0);
		ui.gradient(0, 210, 160, 110, 0, 0xC0000000);
		ui.text(ui.trim(CallClient.name, 92, 4), 10, 24, 4, WHITE);
		String line = connected ? CallClient.clock() + (CallClient.peerMuted ? "  " + tr("peer_muted") : "") : tr(incoming ? "calling_you" : "ringing");
		ui.disc(13, 41.4, 2, connected ? GREEN : accent());
		ui.text(line, 18, 39, 2.2, WHITE);

		if (connected && mine) {
			ui.rect(111, 21, 42, 74, accent());
			ui.live(Lens.TEXTURE, Lens.readyW, Lens.readyH, true, Lens.front, 112, 22, 40, 72);
		}
		if (incoming) {
			if (ui.roundButton("hang", 44, 262, 19, RED, WHITE)) CallClient.hangup();
			if (ui.roundButton(CallClient.video ? "video" : "call", 116, 262, 19, GREEN, WHITE)) CallClient.accept();
			ui.center(tr("decline"), 44, 286, 2, WHITE);
			ui.center(tr("accept"), 116, 286, 2, WHITE);
			return;
		}
		if (control(CallClient.muted ? "micoff" : "mic", "mute", 16, 236, CallClient.muted)) CallClient.toggleMute();
		if (control("speaker", "speaker", 46, 246, CallClient.speaker)) CallClient.toggleSpeaker();
		if (control(CallClient.camera ? "video" : "videooff", "camera", 114, 246, CallClient.camera)) CallClient.camera = !CallClient.camera;
		if (control("flip", "flip", 144, 236, false)) Lens.front = !Lens.front;
		if (ui.roundButton("hang", 80, 262, 18, RED, WHITE)) {
			CallClient.hangup();
			return;
		}
		if (ui.roundButton("message", 80, 224, 10, GLASS, WHITE)) chat(CallClient.peer);
	}

	static boolean control(String icon, String key, double cx, double cy, boolean on) {
		boolean hit = ui.roundButton(icon, cx, cy, 12, on ? WHITE : GLASS, on ? 0xFF16171A : WHITE);
		ui.center(tr("ctl." + key), cx, cy + 15, 2, WHITE);
		return hit;
	}
}
