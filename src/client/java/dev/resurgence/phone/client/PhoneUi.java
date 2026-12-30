package dev.resurgence.phone.client;

import dev.resurgence.phone.ResurgencePhone;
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

	enum App { LOCK, HOME, CALLS, CONTACTS, MESSAGES, CHAT, CAMERA, ALBUM, PHOTO, SEND, CLOCK, SETTINGS, CALL, ADD, INSTA, IPOST, ICOMMENTS, IPROFILE, SHADE, DIAL, GAMES, GAME, DUELS, BOARD, RANK, FILM, GROUP, GATHER, AUDIO, UPDATE, MODEL, COLOR, TUBE, CODE, IREELS, ISEARCH, IACTIVITY, ISTORY, ADMIN, FONT, TUNES, WEB, AI, VOICE, GIFS }

	private record Person(UUID id, String name, boolean online) {}
	/** Ref is the match a notification of the games is about. */
	record Note(String icon, int color, String title, String body, App target, UUID who, String ref) {}

	/** The screen, and the left one of the phones that open. */
	static final Ui MAIN = new Ui("screen"), SIDE = new Ui("side");
	/** The one that is being drawn. */
	static Ui ui = MAIN;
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
	static final String[] MODES = {"photo", "selfie", "portrait", "video"};
	private static final int VIDEO = 3;
	static final String[] FILTERS = {"natural", "warm", "cold", "mono", "sculk"};

	static boolean dirty = true, hoverDirty;
	static long lastDraw, appSince, toastUntil, flashUntil, shotAt;
	static String toast = "";
	private static Note banner;
	private static long bannerUntil;
	private static App under = App.HOME;
	static double scroll;
	static UUID chatWith;
	/** The group on the screen, instead of a friend; null otherwise. */
	private static String chatGroup;
	/** For a new group, or new members of the open one. */
	private static final java.util.Set<UUID> picked = new java.util.LinkedHashSet<>();
	private static String groupName = "";
	private static boolean gatherMore;
	static String photo = "";
	static App photoBack = App.ALBUM;
	static boolean pickForChat, pickForInsta, deleteAsked;
	private static boolean managing;
	private static UUID removing;
	static final StringBuilder input = new StringBuilder();
	static final List<Note> notes = new ArrayList<>();

	static int mode, timer;
	/** The side of the camera for videos; it can change while recording. */
	static boolean videoFront;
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
		if (next == App.LOCK && Store.settings.lockEach && Account.open) Account.locked = true;
		if (!Account.open && next != App.LOCK || Account.locked && next != App.LOCK && next != App.CALL) next = App.CODE;
		if (app == App.CODE && next != App.CODE) Account.stopChange();
		if (banner != null && banner.target == next) banner = null;
		if (app == App.CAMERA && next != App.CAMERA && Video.camera()) Video.stop();
		if (app == App.FILM) Film.close();
		if (app == App.AUDIO) Devices.stop();
		if (next == App.AUDIO) Devices.refresh();
		if (next == App.FONT) SmoothFont.look();
		if (next == App.VOICE) Ai.wake();
		if (app == App.TUBE && next != App.TUBE) Tube.pause();
		if (next == App.TUBE) Tube.open();
		if (app == App.WEB && next != App.WEB) Craftware.leave();
		if (app == App.AI && next != App.AI) Ai.hush();
		if (app == App.CAMERA && next != App.CAMERA) zoom = 1; // a video call has its own
		if (next == App.FILM) Film.open(photo);
		app = next;
		appSince = System.currentTimeMillis();
		scroll = glide = 0;
		deleteAsked = managing = false;
		removing = null;
		InstaUi.reset();
		if (next == App.CONTACTS || next == App.CHAT || next == App.ADD) {
			Link.hurry();
			Bridge.hurry();
		}
		if (next == App.HOME || next == App.CHAT) pickForInsta = false;
		if (next == App.DIAL || next == App.CODE) number = "";
		if (next == App.ADD) look = "";
		if (next == App.CALLS) {
			Store.book.missedCalls = 0;
			Store.saveBook();
		}
		if (next == App.CAMERA) {
			if (!hintSeen) toast(tr("hint.look"));
			hintSeen = true;
			mode = 0;
			videoFront = false;
			zoom = 1;
		}
		dirty();
	}

	static void showCall() {
		go(App.CALL);
	}

	static void callEnded() {
		zoom = 1;
		// with the phone away the missed call must stay marked as new
		if (app == App.CALL) go(PhoneView.open() || PhoneView.held ? App.CALLS : App.LOCK);
	}

	static void lock() {
		if (!CallClient.active() && !PhoneView.held) go(App.LOCK);
	}


	/** Opens the conversation; used by contacts, calls and notifications. */
	static void chat(UUID id) {
		Store.Contact c = Store.contact(id);
		if (c == null) return;
		chatWith = id;
		chatGroup = null;
		c.unread = 0;
		Store.saveBook();
		notes.removeIf(n -> id.equals(n.who));
		go(App.CHAT);
	}

	static void chat(Store.Group g) {
		chatGroup = g.id;
		chatWith = null;
		g.unread = 0;
		Store.saveBook();
		notes.removeIf(n -> ("group:" + g.id).equals(n.ref));
		go(App.CHAT);
	}

	private static Store.Group group() {
		return chatGroup == null ? null : Store.book.groups.get(chatGroup);
	}

	static void onGroupMessage(Store.Group g, Store.Message m, byte[] jpeg) {
		picture(m, jpeg);
		Store.addMessage(g.messages, m);
		if (PhoneView.open() && app == App.CHAT && g.id.equals(chatGroup)) {
			scroll = 0;
		} else {
			g.unread++;
			String shown = shown(m);
			note(new Note("people", 0xFF8E6BE8, g.name, Store.nameOf(UUID.fromString(m.from)) + ": " + shown, App.CHAT, null, "group:" + g.id));
		}
		CallClient.play(SoundEvents.SCULK_CLICKING, 1.3F);
		dirty();
	}

	private static String shown(Store.Message m) {
		return m.photo.isEmpty() ? m.text : Gif.is(m.photo) ? "GIF" : tr("a_photo");
	}

	private static void picture(Store.Message m, byte[] jpeg) {
		if (jpeg.length == 0) return;
		try {
			m.photo = Gif.is(jpeg) ? Gif.save(jpeg) : Store.savePhoto(Pictures.fromJpeg(jpeg, 1024), "in_", 0.85F);
		} catch (IOException e) {
			m.text = tr("photo_broken");
		}
	}

	static void onMessage(UUID from, Store.Contact c, Store.Message m, byte[] jpeg) {
		picture(m, jpeg);
		Store.addMessage(c.messages, m);
		String shown = shown(m);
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

	/** The matter of a notification is settled. */
	static void forget(String ref) {
		notes.removeIf(n -> ref.equals(n.ref));
		if (banner != null && ref.equals(banner.ref)) banner = null;
		PhoneHud.forget(ref);
	}

	static void instaNotice(String who, String text) {
		note(new Note("insta", 0xFFD6457A, who, text, App.INSTA, null, null));
		CallClient.play(SoundEvents.SCULK_CLICKING, 1.6F);
	}

	static void follow(Note n) {
		if (n == banner) banner = null;
		if (n.ref != null && n.ref.startsWith("ask:")) {
			notes.remove(n);
			go(App.ADD);
		} else if (n.ref != null && n.ref.startsWith("group:")) {
			notes.remove(n);
			Store.Group g = Store.book.groups.get(n.ref.substring(6));
			if (g != null) chat(g);
		} else if (n.target == App.CHAT) {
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
		return switch (app) {
			case INSTA, ICOMMENTS, IPROFILE, IPOST, IREELS, ISEARCH, IACTIVITY, ISTORY -> true;
			default -> false;
		};
	}

	static void sendText() {
		String s = input.toString().strip();
		if (s.isEmpty()) return;
		input.setLength(0);
		say(s, "");
		Fx.word(s);
	}

	/** Into the open conversation. */
	private static void say(String text, String photoName) {
		Store.Group g = group();
		if (g != null) post(g, text, photoName);
		else if (chatWith != null) post(chatWith, text, photoName);
	}

	private static Store.Message written(String text, String photoName) {
		Store.Message m = new Store.Message();
		m.mine = true;
		m.id = UUID.randomUUID().toString();
		m.text = text;
		m.photo = photoName;
		m.time = System.currentTimeMillis();
		return m;
	}

	static void post(Store.Group g, String text, String photoName) {
		if (g.over) return;
		Store.Message m = written(text, photoName);
		m.missing = new ArrayList<>(g.members.keySet());
		Friends.deliver(g, m, null);
		Store.addMessage(g.messages, m);
		sent();
	}

	static void post(UUID to, String text, String photoName) {
		Store.Contact c = Store.contact(to);
		if (c == null) return;
		Store.Message m = written(text, photoName);
		Friends.deliver(to, m);
		Store.addMessage(c.messages, m);
		sent();
	}

	private static void sent() {
		CallClient.play(SoundEvents.SCULK_CLICKING, 1.8F);
		scroll = 0;
		dirty();
	}

	// ---- input from the screen ----

	static void mouse(double x, double y) {
		double oldX = ui.mouseX, oldY = ui.mouseY;
		ui.mouse(x, y);
		if (Math.abs(oldX - ui.mouseX) + Math.abs(oldY - ui.mouseY) > 0.4) {
			hoverDirty = true;
			if (GamesUi.dragging()) dirty = true;
		}
		// the other half of a phone that opens is at the left, and below when it lies
		double next = Ui.W + 2.4;
		SIDE.mouse(MAIN.lie ? x : x + next, MAIN.lie ? y - next : y);
	}

	static void press() {
		if (onSide()) SIDE.click = true;
		else ui.click = ui.down = true;
		pressedAt = System.nanoTime();
		dirty();
	}

	static void release() {
		ui.release = true;
		ui.down = false;
		dirty();
	}

	/** A key for the game on the screen; false when it means nothing there. */
	static boolean key(int key, boolean again) {
		if (app == App.HOME && !again) Fx.key(key);
		if (app == App.BOARD ? !GamesUi.boardKey(key) : app != App.GAME || !GamesUi.key(key, again)) return false;
		dirty();
		return true;
	}

	private static boolean onSide() {
		return PhoneView.unfolded() > 0.5F && SIDE.inside();
	}

	/** True where the mouse has nothing to press: beside the phone and on the picture of the camera. */
	static boolean free() {
		double x = ui.mouseX, y = ui.mouseY;
		if (onSide()) return false;
		if (!ui.inside()) return true;
		if (app == App.CAMERA) return ui.lie ? x > 24 && x < 236 && y < ui.h - 18 : y > 26 && y < 238 && x < 139;
		if (app != App.CALL || CallClient.state == CallClient.State.INCOMING) return false;
		if (zoomer != null && x > zoomer[0] && y > zoomer[1] && y < zoomer[2]) return false;
		for (double[] b : silencers) if (Math.hypot(x - b[0], y - b[1]) < 9) return false;
		return ui.lie ? y > 18 && y < 120 && x > 26 : y > 56 && y < 208;
	}

	static void wheel(double amount) {
		if (app == App.CAMERA || app == App.CALL && CallClient.camera && CallClient.state != CallClient.State.INCOMING) {
			setZoom(zoom * (float) Math.pow(1.12, amount));
		} else {
			ui.wheel += amount;
		}
		dirty();
	}

	static boolean typing() {
		return app == App.TUBE && Tube.typing() || app == App.TUNES && Tunes.PAGE.typing() || app == App.WEB && (Craftware.writes() || Craftware.PAGE.typing()) || app == App.AI || app == App.ADMIN || app == App.CHAT || app == App.IPOST || app == App.ISEARCH || app == App.ICOMMENTS || app == App.DIAL || app == App.CODE || app == App.ADD || app == App.GATHER && !gatherMore;
	}

	static void type(String s) {
		if (app == App.TUBE) {
			Tube.type(s);
			return;
		}
		if (app == App.TUNES || app == App.WEB && !Craftware.writes()) {
			(app == App.WEB ? Craftware.PAGE : Tunes.PAGE).type(s);
			return;
		}
		if (app == App.DIAL) {
			for (String c : s.split("")) if (List.of(KEYS).contains(c)) press(c);
			return;
		}
		if (app == App.CODE) {
			if (Account.kind == Account.PIN) for (char c : s.toCharArray()) {
				if (c >= '0' && c <= '9') digit("" + c);
			} else for (int cp : s.codePoints().toArray()) {
				if (cp >= 32 && cp != 127 && number.length() < Account.MAX_TEXT - 1 && !Account.busy) number += Character.toString(cp);
			}
			dirty();
			return;
		}
		int max = app == App.WEB ? 300 : app == App.AI ? Ai.MAX : app == App.ADD ? 17 : app == App.GATHER ? 25 : app == App.CHAT ? Friends.MAX_TEXT : app == App.IPOST ? Insta.MAX_CAPTION : Insta.MAX_COMMENT;
		StringBuilder text = new StringBuilder(typed());
		for (int cp : s.codePoints().toArray()) {
			if (cp >= 32 && cp != 127 && text.length() < max - 1) text.appendCodePoint(cp);
		}
		written(text.toString());
	}

	/** What is in the text field of this screen. */
	private static String typed() {
		return app == App.WEB ? Craftware.draft : app == App.AI ? Ai.draft : app == App.ADD ? look : app == App.CHAT ? input.toString() : app == App.GATHER ? groupName : InstaUi.draft;
	}

	private static void written(String s) {
		if (app == App.CHAT) {
			input.setLength(0);
			input.append(s);
		} else if (app == App.ADD) {
			look = s.replaceAll("[^A-Za-z0-9_]", "");
			lookAt = System.currentTimeMillis() + 350;
		} else if (app == App.WEB) {
			Craftware.draft = s;
		} else if (app == App.AI) {
			Ai.draft = s;
		} else if (app == App.GATHER) {
			groupName = s;
		} else {
			InstaUi.draft = s;
		}
		dirty();
	}

	static void erase() {
		if (app == App.TUBE) {
			Tube.key("Backspace", 8);
			return;
		}
		if (app == App.TUNES || app == App.WEB && !Craftware.writes()) {
			(app == App.WEB ? Craftware.PAGE : Tunes.PAGE).key("Backspace", 8);
			return;
		}
		if (app == App.DIAL || app == App.CODE) {
			if (!number.isEmpty()) number = number.substring(0, number.offsetByCodePoints(number.length(), -1));
			dirty();
			return;
		}
		String s = typed();
		if (!s.isEmpty()) written(s.substring(0, s.offsetByCodePoints(s.length(), -1)));
	}

	static void enter() {
		if (app == App.CHAT) sendText();
		else if (app == App.TUBE) Tube.key("Enter", 13);
		else if (app == App.TUNES) Tunes.PAGE.key("Enter", 13);
		else if (app == App.WEB) Craftware.enter();
		else if (app == App.AI) Ai.enter();
		else if (app == App.CODE) confirm();
		else if (app == App.ADD) lookAt = 1;
		else if (app == App.DIAL) callNumber();
		else if (app == App.IPOST) InstaUi.publish(photo);
		else if (app == App.ICOMMENTS) InstaUi.sendComment();
		else if (app == App.GATHER) gathered();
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
			case FILM -> go(App.ALBUM);
			case GROUP, GIFS -> go(App.CHAT);
			case GATHER -> go(gatherMore ? App.GROUP : App.MESSAGES);
			case SEND -> go(App.PHOTO);
			case ADD -> go(App.CONTACTS);
			case SHADE -> go(under);
			case AUDIO -> go(audioBack);
			case UPDATE, MODEL, COLOR, FONT -> go(App.SETTINGS);
			case ADMIN -> {
				if (!Admin.back()) go(App.SETTINGS);
			}
			case CODE -> go(Account.open && !Account.locked ? App.SETTINGS : App.LOCK);
			case TUBE -> {
				if (!Tube.back()) go(App.HOME);
			}
			case TUNES -> {
				if (!Tunes.back()) go(App.HOME);
			}
			case WEB -> {
				if (!Craftware.back()) go(App.HOME);
			}
			case VOICE -> go(Ai.voiceBack);
			case DIAL -> go(App.CALLS);
			case GAME, DUELS, BOARD, RANK -> GamesUi.back();
			case IPOST, ICOMMENTS, IPROFILE, IREELS, ISEARCH, IACTIVITY, ISTORY -> {
				InstaUi.draft = "";
				go(App.INSTA);
			}
			case ALBUM -> go(pickForInsta ? App.INSTA : pickForChat ? App.CHAT : App.HOME);
			default -> go(App.HOME);
		}
		return true;
	}

	// ---- frame ----

	/** True when the phone has to lie on its side. */
	static boolean wide() {
		return turned || app == App.TUBE && Tube.wide();
	}

	/** The key that turns the phone; a video that lies down by itself stands up again too. */
	static void turn() {
		turned = !wide();
		if (!turned) Tube.stand();
		dirty();
	}

	/** The screen is never drawn more often than this: 60 times a second. */
	private static final long GAP = 1_000_000_000L / 60;
	private static long due;
	private static boolean wasLying;

	/** Seconds since the drawing before, and what is left of the last turn of the wheel. */
	private static double sinceLast;
	private static double glide;

	/** Sets the camera for the current app and redraws the screen when something changed. */
	static void frame() {
		boolean seen = PhoneView.visible();
		boolean cameraApp = app == App.CAMERA && (PhoneView.open() || PhoneView.held);
		Lens.wanted = seen && (cameraApp || CallClient.active() && CallClient.camera && CallClient.state != CallClient.State.INCOMING);
		if (cameraApp) {
			int fine = Math.clamp(Store.settings.quality, 0, 2), size = mode == VIDEO ? new int[] {150, 225, 270}[fine] : new int[] {120, 180, 180}[fine];
			Lens.front = front();
			Lens.portrait = mode == 2;
			Lens.zoom = zoom;
			// a video keeps the shape it began with
			boolean flat = Video.camera() ? Video.lying() : PhoneView.lying();
			Lens.width = flat ? size * 16 / 3 : size * 4;
			Lens.height = flat ? size * 4 : size * 16 / 3;
			// the camera draws the world a second time: more pictures only where the game has frames to spare
			int fps = Minecraft.getInstance().getFps();
			Lens.fps = PhoneView.open() || Video.on() ? Math.clamp(fps / 3, 30, 60) : Math.clamp(fps / 5, 15, 30);
		} else {
			Lens.portrait = Lens.night = false;
			Lens.filter = 0;
			Lens.zoom = zoom;
			Lens.width = PhoneView.lying() ? 720 : 360;
			Lens.height = PhoneView.lying() ? 360 : 720;
			Lens.fps = 20;
		}
		GamesUi.tick();
		Tube.tick();
		Craftware.PAGE.show();
		Tunes.PAGE.show();
		if (Devices.test != Devices.Test.OFF && !PhoneView.open()) Devices.stop(); // never listening with the phone away
		MAIN.show();
		SIDE.show();
		if (!seen) return;
		long now = System.nanoTime();
		long sinceDraw = now - lastDraw;
		if (PhoneView.lying() != wasLying) {
			wasLying = !wasLying;
			dirty = true;
		}
		// the drawing before is still being painted, or it is too early for another one
		if (MAIN.busy() || SIDE.busy() || now < due) return;
		// half of that in the hand, where the game needs the time more
		long gap = PhoneView.open() ? 0 : GAP * 2 - 1_000_000;
		boolean moving = Island.moving() || System.currentTimeMillis() < Math.max(Math.max(loudUntil, toastUntil) + 100, Math.max(flashUntil + 100, Math.max(appSince + 200, banner == null ? 0 : bannerUntil + 100)))
				|| shotAt > 0 || app == App.CLOCK && watchRuns || app == App.CODE && (Account.busy || Account.ask == Account.Ask.LOOKING) || app == App.ADD && (!Bridge.ready() || lookAt > 0) || app == App.AUDIO && Devices.test != Devices.Test.OFF || app == App.FILM && Film.playing || InstaUi.animated() || Ai.animated() || app == App.WEB && Craftware.writes() || GamesUi.animated() || Fx.running() || CallClient.state == CallClient.State.RINGING || CallClient.state == CallClient.State.INCOMING;
		if ((app == App.LOCK || Tunes.playing()) && sinceDraw > 250_000_000L) dirty = true;
		boolean need = SIDE.click || ui.click || ui.release || (dirty || hoverDirty || Math.abs(glide) > 0.2) && sinceDraw > gap || moving && sinceDraw > (GamesUi.fast() || InstaUi.animated() ? gap : GAP * 2 - 1_000_000) || sinceDraw > 1_000_000_000L;
		if (!need) return;
		boolean clicked = ui.click;
		dirty = hoverDirty = false;
		lastDraw = now;
		// on average, not each time: the pictures of the game do not fall exactly on a sixtieth of a second
		due = Math.max(due + GAP, now);
		sinceLast = Math.min(0.1, sinceDraw / 1.0e9);
		draw();
		if (PhoneView.unfolded() > 0) side();
		drawNanos += System.nanoTime() - now;
		draws++;
		if (clicked) dirty = true; // show the result of the click on the next frame
	}

	/** The left screen of an open phone: time, notifications, friends and the first apps, whatever the other one shows. */
	private static void side() {
		ui = SIDE;
		try {
			look();
			ui.begin(PhoneView.lying());
			ui.image(backdrop());
			LocalDateTime now = LocalDateTime.now();
			double up = ui.lie ? 12 : 0, nx = ui.lie ? 168 : 8, y = ui.lie ? 24 : 88, faces = ui.lie ? 80 : 216, dock = ui.lie ? 120 : 252;
			ui.center(now.format(DateTimeFormatter.ofPattern("HH:mm")), 80, 30 - up, 14, WHITE);
			ui.center(now.format(DateTimeFormatter.ofPattern("EEEE d MMMM")), 80, 70 - up, 2.6, WHITE);
			Note open = null;
			for (Note n : notes.subList(0, Math.min(4, notes.size()))) {
				if (card(n, nx, y, 144)) open = n;
				y += 31;
			}
			if (notes.isEmpty()) {
				ui.round(nx, y, 144, 28, 8, 0x50101116);
				ui.center(tr("no_notes"), nx + 72, y + 11.4, 2, SOFT);
			}
			List<Person> here = people().stream().filter(Person::online).limit(4).toList();
			UUID call = null;
			if (!here.isEmpty()) {
				ui.round(8, faces, 144, 32, 8, 0x50101116);
				for (int i = 0; i < here.size(); i++) {
					double x = 26 + i * 36;
					friendFace(here.get(i).id, x - 7, faces + 4, 14);
					ui.center(ui.trim(here.get(i).name, 33, 1.9), x, faces + 22, 1.9, WHITE);
					if (ui.clicked(x - 17, faces + 1, 34, 30)) call = here.get(i).id;
				}
			}
			ui.round(6, dock, 148, 46, 14, 0x48FFFFFF);
			App next = null;
			if (tile("clock", null, 25, dock + 23, 0xFF3A3C44, 0)) next = App.CLOCK;
			else if (tile("album", null, 61.7, dock + 23, 0xFFE8743B, 0)) next = App.ALBUM;
			else if (tile("games", null, 98.3, dock + 23, 0xFFA05CF0, 0)) next = App.GAMES;
			else if (tile("gear", null, 135, dock + 23, 0xFF6E7078, 0)) next = App.SETTINGS;
			ui.corners(Phones.now().corner(), 0xFF080809);
			ui.end();
			if (open != null) follow(open);
			else if (call != null) chat(call);
			else if (next != null) go(next);
		} finally {
			ui = MAIN;
		}
	}

	/** A mistake in one app closes that app, not the game. */
	static void draw() {
		try {
			paint();
		} catch (RuntimeException e) {
			if (app == App.HOME) throw e; // nothing left to go back to
			ResurgencePhone.LOG.error("The app {} had to be closed", app, e);
			ui.click = ui.release = false;
			go(App.HOME);
			toast(tr("app_closed"));
		}
	}

	/** What the others must not see on the phone in the hand: everything, except what is known to be harmless. */
	static boolean secret() {
		if (banner != null) return true; // a message
		return switch (app) {
			case HOME, CLOCK, CAMERA, GAMES, GAME, BOARD, INSTA, IREELS, IPROFILE, ISTORY, MODEL, COLOR, FONT -> false;
			case LOCK -> !notes.isEmpty();
			case TUBE -> Tube.state == Tube.State.SIGNING || Tube.typing();
			case TUNES -> Tunes.PAGE.state == Page.State.SIGNING || Tunes.PAGE.typing();
			default -> true;
		};
	}

	private static void paint() {
		look();
		boolean before = secret();
		ui.begin(PhoneView.lying());
		wallpaper();
		// the notification lies above the app, so it gets the click first
		loudness();
		Island.take();
		Note hit = banner != null && app != App.LOCK && app != App.CALL && ui.clicked(ui.w / 2 - 75, 17, 150, 28) ? banner : null;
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
			case FILM -> film();
			case GROUP -> groupScreen();
			case GATHER -> gather();
			case AUDIO -> audio();
			case UPDATE -> update();
			case MODEL -> model();
			case COLOR -> color();
			case FONT -> font();
			case TUBE -> Tube.draw(ui);
			case TUNES -> Tunes.draw();
			case WEB -> Craftware.draw();
			case AI -> Ai.draw();
			case VOICE -> Ai.voiceScreen();
			case GIFS -> gifs();
			case CODE -> code();
			case IREELS -> InstaUi.reels();
			case ISEARCH -> InstaUi.search();
			case IACTIVITY -> InstaUi.activity();
			case ISTORY -> InstaUi.story();
			case ADMIN -> Admin.draw();
		}
		ui.unclip();
		Fx.draw(ui);
		if (app != App.TUBE || !Tube.covers()) {
			bar();
			status();
			heads();
		}
		if (System.currentTimeMillis() < loudUntil) {
			double x = ui.w - 24, y = ui.h / 2 - 50, part = Store.settings.media / 100.0;
			ui.round(x, y, 18, 100, 9, 0xE0202228);
			ui.round(x + 7, y + 10, 4, 66, 2, 0x50FFFFFF);
			ui.round(x + 7, y + 10 + 66 * (1 - part), 4, 66 * part, 2, WHITE);
			ui.disc(x + 9, y + 10 + 66 * (1 - part), 4, WHITE);
			ui.icon(part == 0 ? "speakeroff" : "speaker", x + 9, y + 88, 2.6, WHITE);
		}
		if (System.currentTimeMillis() < toastUntil) {
			double w = ui.width(toast, 2) + 18;
			ui.round(ui.w / 2 - w / 2, low(276), w, 17, 8.5, 0xF2404249);
			ui.center(toast, ui.w / 2, low(276) + 6.2, 2, WHITE);
		}
		if (System.currentTimeMillis() < flashUntil) ui.fill(0xC0FFFFFF);
		Phones.cut(ui);
		Island.draw();
		ui.corners(Phones.now().corner(), 0xFF080809);
		if (hit != null) follow(hit);
		ui.hide = before || secret();
		ui.end();
	}

	private static long loudUntil;
	private static boolean sliding;

	/** Louder or quieter videos, in percent; 0 only shows the slider. */
	static void volume(int step) {
		loud(Store.settings.media + step);
		loudUntil = System.currentTimeMillis() + (step == 0 ? 5000 : 1800);
	}

	private static void loud(int percent) {
		percent = Math.clamp(percent, 0, 100);
		if (percent != Store.settings.media) {
			Store.settings.media = percent;
			Store.saveSettings();
			Tube.loud();
		}
		dirty();
	}

	/** The slider lies above the app and gets the mouse first. */
	private static void loudness() {
		if (app == App.SHADE) loudUntil = 0; // it has a slider of its own
		if (System.currentTimeMillis() >= loudUntil) {
			if (app != App.SHADE) sliding = false;
			return;
		}
		double x = ui.w - 24, y = ui.h / 2 - 50;
		if (ui.click && ui.hover(x - 3, y, 24, 100)) {
			ui.click = false;
			if (ui.mouseY > y + 80) loud(Store.settings.media == 0 ? 60 : 0);
			else sliding = true;
			loudUntil = System.currentTimeMillis() + 3000;
		}
		if (sliding) {
			loud((int) Math.round((1 - (ui.mouseY - y - 10) / 66) * 20) * 5);
			loudUntil = System.currentTimeMillis() + 3000;
			sliding = ui.down;
			ui.release = false;
		}
	}

	private static final int[][] SKIES = {{0xFF1B2A6B, 0xFFD65DB1, 0xFFFF9671, 0xFF4D8DFF}, {0xFF2B1055, 0xFF7597DE, 0xFFB06AF0, 0xFFF08AD0},
			{0xFF7A1F3D, 0xFFFFB347, 0xFFFF5E62, 0xFFFFD27A}, {0xFF0B486B, 0xFF3BB78F, 0xFF56CCF2, 0xFFB7F0AD}, {0xFF0B0D14, 0xFF27304A, 0xFF3A4468, 0xFF161B2B}, {0xFF03141B, 0xFF0B3B44, 0xFF0A2A33, 0xFF041A20}};

	/** A soft picture of coloured light. */
	private static BufferedImage sky(int number) {
		int w = (ui.lie ? Ui.H : Ui.W) * Ui.S, h = (ui.lie ? Ui.W : Ui.H) * Ui.S;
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
				int r = 110 + i * (ui.lie ? 60 : 100);
				g.drawOval(w / 2 - r, h + 30 - r, r * 2, r * 2);
			}
			java.util.Random r = new java.util.Random(7);
			g.setColor(new java.awt.Color(42, 216, 200, 120));
			for (int i = 0; i < 60; i++) g.fillRect(r.nextInt(w / 6) * 6, r.nextInt(h / 6) * 6, 4, 4);
		}
		g.dispose();
		return img;
	}

	private static BufferedImage backdrop;
	private static Object backdropOf;
	private static final Moving[] BACKDROPS = {new Moving("backdrop"), new Moving("backdrop_wide")};

	/** Wallpaper and shadow over it as one picture, painted again only when something changes. */
	private static BufferedImage backdrop() {
		BufferedImage own = Store.settings.wallpaperPhoto.isEmpty() ? null : Store.photo(Store.settings.wallpaperPhoto);
		int number = Math.floorMod(Store.settings.wallpaper, walls()), shadow = app == App.SHADE ? 0xB0101116 : own != null ? 0x48000000 : 0x18000000;
		Object of = List.of(own == null ? number : System.identityHashCode(own), shadow, ui.lie);
		if (of.equals(backdropOf)) return backdrop;
		BufferedImage img = new BufferedImage((ui.lie ? Ui.H : Ui.W) * Ui.S, (ui.lie ? Ui.W : Ui.H) * Ui.S, BufferedImage.TYPE_INT_RGB);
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
			ui.fill(BASE);
			return;
		}
		BufferedImage now = backdrop();
		Moving m = BACKDROPS[ui.lie ? 1 : 0];
		if (m.last() != now) m.show(now);
		ui.behind(m.id, app != App.SHADE && Fx.winter());
		if (app == App.LOCK) Fx.watcher(ui);
	}

	/** True where the picture behind is dark in both looks. */
	private static boolean onPicture() {
		return app == App.LOCK || app == App.HOME || app == App.SHADE || app == App.CAMERA || app == App.CALL || app == App.IREELS || app == App.ISTORY || app == App.TUBE;
	}

	static void status() {
		if (Video.screen()) {
			// the screen is being recorded: a click ends it
			ui.disc(49, 8.4, 3.6, WHITE);
			ui.disc(49, 8.4, 2.6, System.currentTimeMillis() / 500 % 2 == 0 ? RED : 0xFFB02A25);
			if (ui.clicked(44, 2, 11, 13)) {
				Video.stop();
				return;
			}
		}
		if (app == App.CAMERA) return;
		int ink = onPicture() ? WHITE : INK;
		if (CallClient.active() && app != App.CALL && ui.lie) { // a phone that stands has the island
			// green time during a call, as on every phone
			ui.round(7, 3.5, 36, 10, 5, CallClient.sharing ? RED : GREEN);
			ui.icon(CallClient.sharing ? "share" : "call", 13, 8.5, 1.8, WHITE);
			ui.text(CallClient.clock(), 18, 6.3, 2, WHITE);
			if (ui.clicked(4, 0, 42, 16)) {
				go(App.CALL);
				return;
			}
		} else if (app != App.LOCK) {
			ui.text(LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm")), 12, 6.3, 2.2, ink);
		}
		// signal: full with a friend connected, low while a call loses pictures
		double r = ui.w - Ui.W;
		int bars = CallClient.active() ? 4 - CallClient.pressure() : people().stream().anyMatch(Person::online) ? 4 : 1;
		for (int i = 0; i < 4; i++) ui.round(r + 118 + i * 3, 9.6 - i * 1.4, 2, 1.8 + i * 1.4, 0.7, i < bars ? ink : ink & 0x50FFFFFF);
		ui.round(r + 133.5, 5.6, 12, 6, 2, ink & 0x60FFFFFF);
		ui.round(r + 134.2, 6.3, 9, 4.6, 1.4, ink);
		ui.round(r + 146, 7.4, 1.2, 2.4, 0.6, ink & 0x60FFFFFF);
		if (Store.settings.silent) ui.icon("moon", r + 111, 8.4, 2, ink);
		if (app != App.LOCK && app != App.CALL && ui.clicked(ui.left, 0, ui.full, 16)) {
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
		double x = ui.w / 2, tall = ui.lie ? 12 : 17;
		boolean over = ui.hover(x - 35, ui.h - tall, 70, tall);
		ui.round(over ? x - 27 : x - 24, ui.h - (ui.lie ? 6 : 9), over ? 54 : 48, 2.6, 1.3, onPicture() ? 0xE0FFFFFF : INK);
		if (ui.clicked(x - 35, ui.h - tall, 70, tall)) {
			go(app == App.HOME ? App.LOCK : App.HOME);
			return;
		}
		if (app == App.HOME || app == App.CALL) return;
		double y = ui.h - (ui.lie ? 5 : 8);
		ui.icon("back", x - 56, y, ui.hover(x - 70, ui.h - tall, 28, tall) ? 2.6 : 2, onPicture() ? 0xE0FFFFFF : INK);
		if (ui.clicked(x - 70, ui.h - tall, 28, tall)) back();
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
		ui.round(ui.w / 2 - 75, y + 1, 150, 28, 8, 0x40000000);
		card(banner, ui.w / 2 - 75, y, 150);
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
		if (ui.roundButton("flip", 84, 31, 9, wide() ? accent() : 0x40FFFFFF, WHITE)) turn();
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
		if (toggle("rec", "record", 10, 104, Video.screen())) {
			record(under == App.LOCK ? App.HOME : under);
			return;
		}
		if (toggle("share", "share", 82, 104, CallClient.sharing)) {
			CallClient.toggleShare();
			if (CallClient.sharing) go(under);
			return;
		}
		// volume of the videos
		ui.round(10, 132, 140, 20, 9, 0x40FFFFFF);
		ui.icon(s.media == 0 ? "speakeroff" : "speaker", 23, 142, 3, WHITE);
		ui.round(38, 140.5, 100, 3, 1.5, 0x60FFFFFF);
		ui.round(38, 140.5, s.media, 3, 1.5, WHITE);
		ui.disc(38 + s.media, 142, 4, WHITE);
		if (ui.clicked(10, 132, 24, 20)) loud(s.media == 0 ? 60 : 0);
		if (ui.click && ui.hover(34, 132, 114, 20)) sliding = true;
		if (sliding) {
			loud((int) Math.round((ui.mouseX - 38) / 5) * 5);
			sliding = ui.down;
		}
		double y = 162;
		if (ui.lie) {
			ui.shift(160, 0);
			y = 24;
		}
		if (notes.isEmpty()) {
			ui.center(tr("no_notes"), 80, ui.lie ? 85 : 176, 2, SOFT);
			return;
		}
		ui.text(tr("notes"), 12, y, 2.2, WHITE);
		ui.right(tr("clear"), 148, y, 2.2, SOFT);
		if (ui.clicked(110, y - 5, 46, 14)) notes.clear();
		y += 11;
		for (Note n : notes.stream().limit(4).toList()) {
			if (card(n, 6, y, 148)) {
				follow(n);
				return;
			}
			y += 31;
		}
	}

	/** Starts the recording of the screen and shows this app, or ends it. */
	private static void record(App next) {
		if (Video.screen()) Video.stop();
		else if (Video.camera()) toast(tr("rec.busy"));
		else {
			go(next);
			Video.start(true);
			if (Video.screen()) toast(tr("rec.on"));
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

	/** A height near the bottom of a standing phone, on this one. */
	static double low(double y) {
		return ui.lie ? ui.h - Ui.H + y + 9 : y;
	}

	/** Lists have two columns on a phone that lies. */
	static int lines(int rows) {
		return ui.lie ? (rows + 1) / 2 : rows;
	}

	/** The place of a row of a list; what follows is drawn from the left edge of its column. */
	static double cell(int i, double y, double tall) {
		if (ui.lie) ui.shift(i % 2 * 160, 0);
		return y + (ui.lie ? i / 2 : i) * tall;
	}

	/** Starts a scrolling list and returns its first y. */
	static double list(double top, double bottom, double content) {
		bottom = low(bottom);
		// the wheel gives a push, and the list slides until it is used up
		glide -= ui.wheel * 24;
		double step = glide * (1 - Math.exp(-sinceLast * 16)), to = scroll + (Math.abs(glide) < 0.2 ? glide : step);
		glide -= to - scroll;
		scroll = Math.clamp(to, 0, Math.max(0, content - (bottom - top)));
		if (scroll != to) glide = 0;
		ui.clip(ui.left - ui.at(), top, ui.full, bottom - top);
		return top - scroll;
	}

	/** The face of a Minecraft account. */
	static void face(UUID player, double x, double y, double size) {
		ui.quad(Friends.skin(player == null ? new UUID(0, 0) : player).body().texturePath(), x, y, size, size, 8 / 64F, 8 / 64F, 16 / 64F, 16 / 64F);
	}

	/** The face of a contact. */
	static void friendFace(UUID id, double x, double y, double size) {
		face(Store.gameOf(id), x, y, size);
	}

	private static void groupFace(double x, double y, double size) {
		ui.disc(x + size / 2, y + size / 2, size / 2, 0xFF8E6BE8);
		ui.icon("people", x + size / 2, y + size / 2, size * 0.2, WHITE);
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
		ui.center(tr(key), ui.w / 2, ui.lie ? 95 : 150, 2, DIM);
	}

	// ---- apps ----

	static void lockScreen() {
		LocalDateTime now = LocalDateTime.now();
		ui.icon("lock", 80, 26, 3, WHITE);
		ui.center(now.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)), 80, 42, 2.2, WHITE);
		ui.center(now.format(DateTimeFormatter.ofPattern("HH:mm")), 80, 56, 14, WHITE);
		double y = ui.lie ? 24 : 110;
		boolean song = !Tunes.PAGE.text("song").isEmpty();
		if (song) {
			if (Island.card(ui.lie ? 168 : 8, y)) {
				go(App.TUNES);
				return;
			}
			y += 37;
		}
		for (Note n : notes.stream().limit((ui.lie ? 4 : 5) - (song ? 1 : 0)).toList()) {
			if (card(n, ui.lie ? 168 : 8, y, 144)) {
				follow(n);
				return;
			}
			y += 31;
		}
		if (ui.roundButton("games", 24, ui.h - 28, 12, GLASS, WHITE)) {
			go(App.GAMES);
			return;
		}
		if (ui.roundButton("camera", 136, ui.h - 28, 12, GLASS, WHITE)) {
			go(App.CAMERA);
			return;
		}
		ui.center(tr("unlock"), 80, ui.h - 30, 2, WHITE);
		if (ui.clicked(ui.left, 0, ui.full, ui.h)) go(App.HOME);
	}

	private static void apps() {
		if (tile("people", "contacts", 0, 0xFF8E6BE8, 0)) go(App.CONTACTS);
		else if (tile("album", "album", 1, 0xFFF08A24, 0)) go(App.ALBUM);
		else if (tile("clock", "clock", 2, 0xFF3A3C44, 0)) go(App.CLOCK);
		else if (tile("gear", "settings", 3, 0xFF7A7D87, Updates.waiting() ? 1 : 0)) go(App.SETTINGS);
		else if (tile("plus", "add", 4, 0xFF2BA7A0, Store.book.asking.size())) go(App.ADD);
		else if (tile("games", "games", 5, 0xFF5557E0, Games.waiting())) go(App.GAMES);
		else if (tile("craftube", "craftube", 6, WHITE, 0)) go(App.TUBE);
		else if (tile("craftunes", "craftunes", 7, WHITE, 0)) go(App.TUNES);
		else if (tile("craftware", "craftware", 8, WHITE, 0)) go(App.WEB);
		else if (tile("spark", "ai", 9, 0xFF7A4FE0, 0)) go(App.AI);
	}

	/** One of the sixteen places of a page: four rows of four, or two of eight. */
	private static boolean tile(String icon, String name, int at, int color, int badge) {
		return ui.lie ? tile(icon, name, 27 + at % 8 * 38, 59 + at / 8 * 41, color, badge) : tile(icon, name, 25 + at % 4 * 36.67, 83 + at / 4 * 41, color, badge);
	}

	/** Apps before the games on the home screen. */
	private static final int APPS = 10;

	private static int page;
	private static double swipe = -1;
	/** Turned on its side with the key; stays so until the phone goes back to the pocket. */
	static boolean turned;

	static void home() {
		// the day outside and the day in the world
		boolean lie = ui.lie;
		ui.round(8, lie ? 18 : 20, ui.w - 16, lie ? 22 : 42, lie ? 8 : 10, 0x50101116);
		LocalDateTime now = LocalDateTime.now();
		ui.text(now.format(DateTimeFormatter.ofPattern("HH:mm")), 17, lie ? 23.6 : 29, lie ? 4.4 : 7, WHITE);
		ui.text(ui.trim(now.format(DateTimeFormatter.ofPattern("EEEE d MMMM")), 72, 2), lie ? 58 : 17, lie ? 27 : 51, 2, SOFT);
		Minecraft mc = Minecraft.getInstance();
		if (mc.level != null) {
			long t = mc.level.getDayTime(), hour = (t / 1000 + 6) % 24;
			boolean day = hour >= 6 && hour < 18;
			ui.icon(day ? "sun" : "moon", ui.w - 23, lie ? 29 : 34, lie ? 4 : 5, day ? 0xFFFFD35A : 0xFFC9D4FF);
			ui.right(String.format("%02d:%02d", hour, t % 1000 * 60 / 1000), ui.w - 34, lie ? 26 : 31.6, 2.6, WHITE);
			ui.right(tr("day", t / 24000 + 1), ui.w - (lie ? 60 : 16), lie ? 27 : 51, 2, SOFT);
		}
		int unread = unread();
		int pages = (Games.ALL.length + APPS + 15) / 16;
		page = Math.clamp(page - (int) Math.signum(ui.wheel), 0, pages - 1);
		if (page == 0) apps();
		if (app != App.HOME) return;
		for (int i = 0; i < Games.ALL.length; i++) {
			int at = i + APPS - page * 16;
			if (at < 0 || at > 15) continue;
			String g = Games.ALL[i];
			if (tile(g, "game." + g, at, GamesUi.color(g), 0)) GamesUi.open(g);
		}
		double dots = lie ? 268 : 80, dotsY = lie ? 143 : 240;
		for (int i = 0; i < pages; i++) {
			double cx = dots + (i - (pages - 1) / 2.0) * 8;
			ui.disc(cx, dotsY, i == page ? 1.8 : 1.4, i == page ? WHITE : 0x80FFFFFF);
		}
		// the dots, or a swipe that starts between the apps
		if (ui.clicked(dots - 30, dotsY - 6, 60, 13)) page = (page + 1) % pages;
		else if (ui.click && ui.mouseY > (lie ? 42 : 62) && ui.mouseY < (lie ? 124 : 234)) swipe = ui.mouseX;
		if (ui.release && swipe >= 0) {
			if (Math.abs(ui.mouseX - swipe) > 12) page = Math.clamp(page + (ui.mouseX < swipe ? 1 : -1), 0, pages - 1);
			swipe = -1;
		}
		double dock = ui.w / 2, dockY = lie ? 143.5 : 275;
		ui.round(dock - 74, lie ? 126 : 252, 148, lie ? 35 : 46, lie ? 12 : 14, 0x48FFFFFF);
		if (tile("call", null, dock - 55, dockY, 0xFF30B457, Store.book.missedCalls)) go(App.CALLS);
		else if (tile("message", null, dock - 18.3, dockY, 0xFF1F86F5, unread)) go(App.MESSAGES);
		else if (tile("camera", null, dock + 18.3, dockY, 0xFF3A3C44, 0)) go(App.CAMERA);
		else if (tile("insta", null, dock + 55, dockY, 0xFFD6457A, 0)) go(App.INSTA);
	}

	/** An app on the home screen; without a name in the dock. */
	static boolean tile(String icon, String name, double cx, double cy, int color, int badge) {
		if (Fx.party()) {
			double t = System.currentTimeMillis() / 130.0;
			cy += Math.sin(t + cx * 0.07) * 3;
			color = java.awt.Color.HSBtoRGB((float) ((System.currentTimeMillis() % 3000) / 3000.0 + cx / 160 + cy / 320), 0.65F, 0.9F);
		}
		double r = ui.hover(cx - 17, cy - 15, 34, name == null ? 30 : 39) ? 14.5 : 13.5;
		BufferedImage face = icon.startsWith("craft") ? Pictures.own("app/" + icon) : null;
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

	static int unread() {
		return Store.book.contacts.values().stream().mapToInt(c -> c.unread).sum() + Store.book.groups.values().stream().mapToInt(g -> g.unread).sum();
	}

	static void calls() {
		title(tr("app.calls"), true);
		if (ui.roundButton("dial", ui.w - 16, 30, 9, GREEN, WHITE)) {
			go(App.DIAL);
			return;
		}
		List<Store.CallEntry> all = List.copyOf(Store.book.calls);
		if (all.isEmpty()) empty("no_calls");
		double first = list(43, 298, lines(all.size()) * 30);
		for (int i = 0; i < all.size(); i++) {
			Store.CallEntry e = all.get(i);
			double y = cell(i, first, 30);
			if (y > 13 && y < 298) {
				Store.Group g = e.group == null ? null : Store.book.groups.get(e.group);
				UUID id = e.group == null ? UUID.fromString(e.id) : null;
				if (id != null) friendFace(id, 8, y + 6, 18);
				else groupFace(8, y + 6, 18);
				ui.text(ui.trim(e.name, 70, 3), 32, y + 6, 3, e.missed ? RED : INK);
				ui.icon(e.outgoing ? "out" : "in", 35, y + 21, 1, e.missed ? RED : DIM);
				String info = e.missed ? tr("missed") : e.seconds == 0 ? tr(e.outgoing ? "unanswered" : "refused") : e.seconds < 60 ? e.seconds + " s" : e.seconds / 60 + " min";
				ui.text(ui.trim(when(e.time) + " " + info, 65, 2), 40, y + 18, 2, DIM);
				if (id != null || g != null) {
					if (ui.roundButton("message", 116, y + 15, 9, PANEL, accent())) {
						ui.unclip();
						if (g != null) chat(g);
						else chat(id);
						return;
					}
					if (ui.roundButton(e.video ? "video" : "call", 142, y + 15, 10, GREEN, WHITE)) {
						if (g != null) CallClient.dial(g, e.video);
						else CallClient.dial(id, e.video);
					}
				}
				ui.rect(32, y + 29.5, 120, 0.4, LINE);
			}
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
		double call = ui.lie ? 138 : 272;
		if (ui.roundButton("call", 80, call, 16, GREEN, WHITE)) callNumber();
		if (!number.isEmpty() && ui.roundButton("back", 120, call, 10, BASE, INK)) number = number.substring(0, number.length() - 1);
		if (ui.lie) ui.fit(106, 250, 160, 18);
		for (int i = 0; i < 12; i++) {
			double cx = 40 + i % 3 * 40, cy = 124 + i / 3 * 36;
			ui.disc(cx, cy, ui.hover(cx - 15, cy - 15, 30, 30) ? 16 : 15, FIELD);
			ui.center(KEYS[i], cx, cy - (LETTERS[i].isEmpty() ? 4 : 7), 4, INK);
			if (!LETTERS[i].isEmpty()) ui.center(LETTERS[i], cx, cy + 5, 1.6, DIM);
			if (ui.clicked(cx - 16, cy - 16, 32, 32)) press(KEYS[i]);
		}
	}

	private static void digit(String d) {
		if (number.length() >= Account.MAX || Account.busy) return;
		number += d;
		CallClient.play(SoundEvents.NOTE_BLOCK_BIT.value(), 1.2F);
		dirty();
	}

	private static void confirm() {
		if (number.length() < Account.MIN) return;
		String n = number;
		number = "";
		readable = false;
		Account.enter(n);
	}

	/** The letters of the code can be read. */
	private static boolean readable;

	private static void kind(int kind) {
		if (Account.kind == kind) return;
		Account.kind = kind;
		Account.problem = number = "";
		dirty();
	}

	/** A code of letters is typed on the keyboard. */
	private static void word() {
		boolean ready = number.length() >= Account.MIN;
		ui.round(10, 150, 140, 24, 8, FIELD);
		String shown = readable ? number : "•".repeat(number.codePointCount(0, number.length()));
		while (ui.width(shown, 2.8) > 108) shown = shown.substring(1);
		if (number.isEmpty()) ui.text(tr("code.type"), 17, 158.8, 2.2, DIM);
		else ui.text(shown, 17, 157.6, 2.8, INK);
		if (System.currentTimeMillis() / 500 % 2 == 0) ui.rect(17.5 + (number.isEmpty() ? -2 : ui.width(shown, 2.8)), 155, 0.7, 14, accent());
		if (ui.roundButton("eye", 139, 162, 7, readable ? accent() : FIELD, readable ? WHITE : DIM)) readable = !readable;
		if (ui.roundButton("check", 80, 200, 15, ready ? GREEN : FIELD, ready ? WHITE : DIM)) confirm();
	}

	/** The code of the phone: asked once in each run of the game, or chosen the first time. */
	private static void code() {
		Account.Ask ask = Account.ask;
		if (Account.changing) title("", true);
		ui.icon("lock", 80, 30, 4, accent());
		String key = switch (ask) {
			case LOOKING -> "code.looking";
			case ENTER -> Account.changing ? "code.old" : "code.enter";
			case CHOOSE -> Account.changing ? "code.new" : "code.choose";
			case REPEAT -> "code.repeat";
			case CHANGED -> "code.restart";
		};
		double y = 44;
		for (String s : ui.wrap(tr(key), 144, 2.8)) {
			ui.center(s, 80, y, 2.8, INK);
			y += 11;
		}
		if (ask == Account.Ask.CHANGED) return;
		if (Account.busy || ask == Account.Ask.LOOKING) {
			double t = System.currentTimeMillis() % 1200 / 1200.0;
			for (int i = 0; i < 3; i++) ui.disc(70 + i * 10, 88, 2 + Math.max(0, Math.sin((t - i * 0.15) * Math.PI * 2)), accent());
		} else if (Account.kind == Account.PIN) {
			int n = Math.max(Account.MIN, number.length());
			for (int i = 0; i < n; i++) {
				double x = 80 + (i - (n - 1) / 2.0) * 10;
				if (i < number.length()) ui.disc(x, 80, 3, INK);
				else ui.ring(x, 80, 3, 0.8, DIM);
			}
		}
		String under = !Account.problem.isEmpty() ? Account.problem : tr(ask == Account.Ask.ENTER ? Account.locked ? "code.each" : "code.once" : "code.keep." + Account.kind);
		List<String> lines = ui.wrap(under, 148, 2);
		for (int i = 0; i < Math.min(3, lines.size()); i++) ui.center(lines.get(i), 80, 92 + i * 8.5, 2, Account.problem.isEmpty() ? DIM : RED);
		boolean pin = Account.kind == Account.PIN;
		if (!Account.busy && ask == Account.Ask.CHOOSE) {
			double top = ui.lie ? 128 : 118;
			for (int i = 0; i < 3; i++) {
				double x = 8 + i * 49;
				boolean on = Account.kind == i;
				ui.round(x, top, 46, 14, 7, on ? accent() : FIELD);
				ui.center(tr("code.kind." + i), x + 23, top + 4.6, 2, on ? WHITE : INK);
				if (ui.clicked(x, top, 46, 14)) kind(i);
			}
		} else if (!Account.busy && ask == Account.Ask.ENTER) {
			double top = ui.lie ? 138 : 290;
			ui.center(tr(pin ? "code.letters" : "code.numbers"), 80, top, 2.2, accent());
			if (ui.clicked(40, top - 5, 80, 16)) kind(pin ? Account.PASSWORD : Account.PIN);
		}
		if (ui.lie) ui.fit(120, 270, 160, 14);
		if (!pin) {
			if (!Account.busy && ask != Account.Ask.LOOKING) word();
			return;
		}
		for (int i = 0; i < 12; i++) {
			double cx = 40 + i % 3 * 40, cy = 150 + i / 3 * 36;
			if (i == 9) {
				if (!number.isEmpty() && ui.roundButton("back", cx, cy, 11, BASE, INK)) erase();
				continue;
			}
			if (i == 11) {
				boolean ready = number.length() >= Account.MIN;
				if (ui.roundButton("check", cx, cy, 15, ready ? GREEN : FIELD, ready ? WHITE : DIM)) confirm();
				continue;
			}
			ui.disc(cx, cy, ui.hover(cx - 15, cy - 15, 30, 30) ? 16 : 15, FIELD);
			ui.center(KEYS[i], cx, cy - 4, 4, INK);
			if (ui.clicked(cx - 16, cy - 16, 32, 32)) digit(KEYS[i]);
		}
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
		if (ui.roundButton("plus", ui.w - 15, 30, 9, GREEN, WHITE)) {
			go(App.ADD);
			return;
		}
		if (ui.roundButton("trash", ui.w - 38, 30, 9, managing ? RED : PANEL, INK)) managing = !managing;
		List<Person> all = people();
		if (all.isEmpty()) empty("nobody");
		double first = list(43, 298, lines(all.size()) * 32);
		for (int i = 0; i < all.size(); i++) {
			Person p = all.get(i);
			double y = cell(i, first, 32);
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
		}
	}

	private static double paragraph(String key, double y, int color) {
		for (String s : ui.wrap(tr(key), 132, 2)) {
			ui.text(s, 14, y, 2, color);
			y += 9;
		}
		return y;
	}

	/** The name searched among everybody with a phone, when to ask for it, and the answer. */
	private static String look = "";
	private static long lookAt;
	private static List<Account.Person> found = List.of();

	private static void people(String text) {
		if (lookAt > 0 && System.currentTimeMillis() >= lookAt) {
			lookAt = 0;
			Account.find(text, all -> {
				if (!text.equals(look)) return;
				if (all == null) toast(tr("bridge.off"));
				found = all == null ? List.of() : all.stream().filter(p -> !p.link().equals(java.util.HexFormat.of().formatHex(Vault.linkPublic))).toList();
				dirty();
			});
		}
		if (text.length() < 2) ui.center(tr("add.search.short"), ui.w / 2, 80, 2, DIM);
		else if (found.isEmpty() && lookAt == 0) ui.center(tr("add.search.none"), ui.w / 2, 80, 2, DIM);
		double first = list(66, 298, lines(found.size()) * 28);
		for (int i = 0; i < found.size(); i++) {
			Account.Person p = found.get(i);
			double y = cell(i, first, 28);
			UUID game = UUID.fromString(p.id());
			byte[] key = java.util.HexFormat.of().parseHex(p.link());
			String id = Vault.idOf(key).toString();
			face(game, 8, y + 5, 18);
			ui.text(ui.trim(p.name(), 84, 2.6), 31, y + 6, 2.6, INK);
			boolean friend = Store.book.contacts.containsKey(id), asked = Store.book.asked.containsKey(id);
			ui.text(tr(friend ? "add.search.friend" : asked ? "ask.waiting" : "add.search.phone"), 31, y + 16.5, 2, DIM);
			if (friend) {
				if (ui.roundButton("message", 143, y + 14, 9, PANEL, accent())) {
					ui.unclip();
					chat(UUID.fromString(id));
					return;
				}
			} else if (!asked && ui.roundButton("plus", 143, y + 14, 9, GREEN, WHITE)) {
				Store.Member m = new Store.Member();
				m.key = Vault.b64(key);
				m.name = p.name();
				m.game = game;
				Friends.ask(id, m);
			}
			ui.rect(31, y + 27.5, 121, 0.4, LINE);
		}
		ui.unclip();
	}

	private static void addFriend() {
		title(tr("app.add"), true);
		Friends.open();
		boolean on = Bridge.ready(), late = !on && System.currentTimeMillis() - appSince > 7000;
		if (late) Link.prepareCode();
		ui.round(8, 43, 144, 17, 8.5, FIELD);
		ui.icon("search", 18, 51.5, 2.2, DIM);
		ui.text(look.isEmpty() ? tr("add.search") : look, 27, 48.6, 2.2, look.isEmpty() ? DIM : INK);
		if (System.currentTimeMillis() / 500 % 2 == 0) ui.rect(27 + (look.isEmpty() ? 0 : ui.width(look, 2.2)), 47.6, 0.7, 8, accent());
		if (!look.isEmpty()) {
			people(look);
			return;
		}
		ui.round(8, 64, 144, 78, 10, PANEL);
		paragraph("add.how", 70, INK);
		if (button(tr("add.copy"), 80, 107, 116, GREEN)) {
			Store.settings.codeGiven = true;
			Store.saveSettings();
			Minecraft.getInstance().keyboardHandler.setClipboard(Link.code(Minecraft.getInstance().getUser().getName()));
			toast(tr("add.copied"));
		}
		if (button(tr("add.paste"), 80, 128, 116, accent())) Friends.paste(Minecraft.getInstance().keyboardHandler.getClipboard());
		ui.disc(14, 146.4, 2, on ? GREEN : late ? RED : DIM);
		ui.text(tr(on ? "bridge.on" : late ? "bridge.off" : "bridge.wait"), 19, 144, 2, DIM);

		int rows = Store.book.asking.size() + Store.book.asked.size();
		double bottom = late ? 262 : 298;
		ui.shift(160, 0); // beside, on a phone that lies
		if (rows == 0) {
			double y = ui.lie ? 60 : 160;
			for (String s : ui.wrap(tr("add.note"), 138, 2)) {
				ui.center(s, 80, y, 2, DIM);
				y += 9;
			}
		} else {
			double y = list(ui.lie ? 43 : 154, bottom, rows * 28);
			for (java.util.Map.Entry<String, Store.Member> e : List.copyOf(Store.book.asking.entrySet())) {
				Store.Member m = e.getValue();
				face(m.game, 8, y + 5, 18);
				ui.text(ui.trim(m.name, 70, 2.6), 31, y + 6, 2.6, INK);
				ui.text(tr("ask.wants"), 31, y + 16.5, 2, DIM);
				if (ui.roundButton("cross", 119, y + 14, 9, PANEL, RED)) Friends.refuse(e.getKey());
				if (ui.roundButton("check", 143, y + 14, 9, GREEN, WHITE)) Friends.accept(e.getKey());
				ui.rect(31, y + 27.5, 121, 0.4, LINE);
				y += 28;
			}
			for (java.util.Map.Entry<String, Store.Member> e : List.copyOf(Store.book.asked.entrySet())) {
				Store.Member m = e.getValue();
				face(m.game, 8, y + 5, 18);
				ui.text(ui.trim(m.name, 90, 2.6), 31, y + 6, 2.6, INK);
				ui.text(tr("ask.waiting"), 31, y + 16.5, 2, DIM);
				if (ui.roundButton("cross", 143, y + 14, 8, PANEL, DIM)) Friends.refuse(e.getKey());
				ui.rect(31, y + 27.5, 121, 0.4, LINE);
				y += 28;
			}
			ui.unclip();
		}
		if (late) { // without the bridge only the code with the address inside can work
			ui.shift(160, 0);
			ui.center(tr("add.old"), 80, low(268), 2, Store.settings.light ? 0xFFB05A00 : 0xFFF0B060);
			if (button(tr("add.old.copy"), 80, low(288), 130, FIELD)) {
				Minecraft.getInstance().keyboardHandler.setClipboard(Link.openCode(Minecraft.getInstance().getUser().getName()));
				toast(tr("add.old.copied"));
			}
		}
	}

	/** A line in the messages: a friend or a group. */
	private record Talk(Person person, Store.Group group) {
		List<Store.Message> messages() {
			Store.Contact c = person == null ? null : Store.contact(person.id);
			return group != null ? group.messages : c == null ? List.of() : c.messages;
		}

		int unread() {
			Store.Contact c = person == null ? null : Store.contact(person.id);
			return group != null ? group.unread : c == null ? 0 : c.unread;
		}

		long time() {
			return messages().isEmpty() ? group == null ? 0 : group.version : messages().getLast().time;
		}

		String name() {
			return group != null ? group.name : person.name;
		}

		void face(double x, double y, double size) {
			if (group != null) groupFace(x, y, size);
			else friendFace(person.id, x, y, size);
		}
	}

	private static List<Talk> talks() {
		List<Talk> all = new ArrayList<>();
		people().forEach(p -> all.add(new Talk(p, null)));
		Store.book.groups.values().forEach(g -> all.add(new Talk(null, g)));
		all.sort((a, b) -> Long.compare(b.time(), a.time()));
		return all;
	}

	static void messages() {
		title(tr("app.messages"), true);
		if (!Store.book.contacts.isEmpty() && ui.roundButton("people", ui.w - 15, 30, 9, GREEN, WHITE)) {
			picked.clear();
			groupName = "";
			gatherMore = false;
			go(App.GATHER);
			return;
		}
		List<Talk> all = talks();
		if (all.isEmpty()) empty("nobody");
		double first = list(43, 298, lines(all.size()) * 34);
		for (int i = 0; i < all.size(); i++) {
			Talk t = all.get(i);
			double y = cell(i, first, 34);
			if (y > 9 && y < 298) {
				if (ui.hover(0, y, 160, 34)) ui.rect(0, y, 160, 34, HOVER);
				t.face(8, y + 7, 20);
				ui.text(ui.trim(t.name(), 84, 3), 34, y + 8, 3, INK);
				String last = tr("write_first");
				if (!t.messages().isEmpty()) {
					Store.Message m = t.messages().getLast();
					last = shown(m);
					if (m.from != null) last = Store.nameOf(UUID.fromString(m.from)) + ": " + last;
					ui.right(when(m.time), 153, y + 9, 2, DIM);
				}
				boolean calling = t.group != null && !CallClient.ongoing(t.group.id).isEmpty();
				ui.text(ui.trim(calling ? tr("group.calling") : last, 104, 2), 34, y + 21, 2, calling ? GREEN : DIM);
				if (t.unread() > 0) {
					ui.disc(147, y + 23, 5.5, accent());
					ui.center("" + Math.min(t.unread(), 9), 147, y + 20.7, 2, WHITE);
				}
				if (ui.clicked(0, y, 160, 34)) {
					ui.unclip();
					if (t.group != null) chat(t.group);
					else chat(t.person.id);
					return;
				}
				ui.rect(34, y + 33.5, 120, 0.4, LINE);
			}
		}
	}

	/** Friends to put in a group: a new one with its name, or the open one. */
	private static void gather() {
		Store.Group g = gatherMore ? group() : null;
		if (gatherMore && (g == null || !Friends.owns(g))) {
			go(App.MESSAGES);
			return;
		}
		title(tr(gatherMore ? "group.more" : "group.new"), true);
		double top = 46;
		if (!gatherMore) {
			ui.round(8, 45, 144, 18, 9, FIELD);
			ui.text(groupName.isEmpty() ? tr("group.name") : ui.trim(groupName, 124, 2.4), 16, 50.6, 2.4, groupName.isEmpty() ? DIM : INK);
			if (System.currentTimeMillis() / 500 % 2 == 0) ui.rect(16 + (groupName.isEmpty() ? 0 : ui.width(groupName, 2.4)), 49.5, 0.7, 9, accent());
			top = 68;
		}
		List<Person> all = people();
		all.removeIf(p -> g != null && g.members.containsKey(p.id.toString()));
		if (all.isEmpty()) empty("group.all_in");
		double first = list(top, 268, lines(all.size()) * 26);
		int room = Friends.MAX_MEMBERS - (g == null ? 0 : g.members.size());
		for (int i = 0; i < all.size(); i++) {
			Person p = all.get(i);
			double y = cell(i, first, 26);
			if (y > top - 26 && y < 268) {
				if (ui.hover(0, y, 160, 26)) ui.rect(0, y, 160, 26, HOVER);
				friendFace(p.id, 10, y + 5, 16);
				ui.text(ui.trim(p.name, 90, 2.6), 33, y + 5.5, 2.6, INK);
				Store.Contact c = Store.contact(p.id);
				boolean old = p.online && c != null && c.phone == 0;
				ui.text(tr(old ? "group.old" : p.online ? "online" : "offline"), 33, y + 15.5, 2, DIM);
				boolean in = picked.contains(p.id);
				ui.disc(143, y + 13, 6, in ? GREEN : FIELD);
				if (in) ui.icon("check", 143, y + 13, 2.4, WHITE);
				if (ui.clicked(0, y, 160, 26) && !old && !picked.remove(p.id)) {
					if (picked.size() < room) picked.add(p.id);
					else toast(tr("group.full", Friends.MAX_MEMBERS + 1));
				}
			}
		}
		ui.unclip();
		if (button(tr(gatherMore ? "group.add" : "group.create"), ui.w / 2, low(286), 110, picked.isEmpty() ? FIELD : GREEN)) gathered();
	}

	private static void gathered() {
		if (picked.isEmpty()) {
			toast(tr("group.pick"));
			return;
		}
		String name = groupName.strip();
		if (name.isEmpty()) name = tr("group.unnamed");
		Store.Group g = Friends.gather(gatherMore ? group() : null, name, List.copyOf(picked));
		picked.clear();
		if (gatherMore) go(App.GROUP);
		else chat(g);
	}

	/** Who is in the open group. */
	private static void groupScreen() {
		Store.Group g = group();
		if (g == null) {
			go(App.MESSAGES);
			return;
		}
		boolean mine = Friends.owns(g);
		title(g.name, true);
		if (mine && !g.over && g.members.size() < Friends.MAX_MEMBERS && ui.roundButton("plus", ui.w - 15, 30, 9, GREEN, WHITE)) {
			picked.clear();
			gatherMore = true;
			go(App.GATHER);
			return;
		}
		double first = list(43, 268, lines(g.members.size() + 1) * 28);
		int at = 0;
		member(Minecraft.getInstance().getUser().getProfileId(), tr("group.you"), mine ? tr("group.owner") : "", cell(at++, first, 28));
		for (java.util.Map.Entry<String, Store.Member> e : List.copyOf(g.members.entrySet())) {
			double y = cell(at++, first, 28);
			UUID id = UUID.fromString(e.getKey());
			boolean online = Link.online(id);
			String state = tr(online ? "online" : "offline") + (e.getKey().equals(g.owner) ? " · " + tr("group.owner") : "");
			if (y > 15 && y < 268) {
				member(Store.gameOf(id), Store.nameOf(id), state, y);
				if (mine) {
					if (ui.roundButton("trash", 142, y + 14, 8, id.equals(removing) ? RED : PANEL, INK)) {
						if (id.equals(removing)) Friends.takeOut(g, e.getKey());
						else toast(tr("group.press_out"));
						removing = id;
					}
				} else if (Store.contact(id) == null && !Store.book.asked.containsKey(e.getKey())) {
					if (ui.roundButton("plus", 142, y + 14, 8, PANEL, accent())) Friends.ask(e.getKey(), e.getValue());
				}
			}
		}
		ui.unclip();
		if (button(tr(deleteAsked ? "insta.sure" : g.over ? "group.delete" : mine ? "group.close" : "group.leave"), ui.w / 2, low(286), 110, RED)) {
			if (!deleteAsked) {
				deleteAsked = true;
				return;
			}
			Friends.leave(g);
			chatGroup = null;
			go(App.MESSAGES);
		}
	}

	private static void member(UUID game, String name, String state, double y) {
		face(game, 8, y + 5, 18);
		ui.text(ui.trim(name, 94, 2.6), 32, y + 6, 2.6, INK);
		ui.text(ui.trim(state, 96, 2), 32, y + 16.5, 2, DIM);
		ui.rect(32, y + 27.5, 120, 0.4, LINE);
	}

	static long lastTime(UUID id) {
		Store.Contact c = Store.contact(id);
		return c == null || c.messages.isEmpty() ? 0 : c.messages.getLast().time;
	}

	static void chatScreen() {
		Store.Group g = group();
		Store.Contact c = g != null || chatWith == null ? null : Store.contact(chatWith);
		if (c == null && g == null) {
			go(App.MESSAGES);
			return;
		}
		title("", true);
		double r = ui.w - Ui.W;
		if (g != null) {
			groupFace(24, 23, 15);
			java.util.Set<UUID> in = CallClient.ongoing(g.id);
			boolean calling = !in.isEmpty() && !g.id.equals(CallClient.group) && !g.over;
			ui.text(ui.trim(g.name, calling ? 50 : 62, 3), 43, 23, 3, INK);
			long here = g.members.keySet().stream().filter(id -> Link.online(UUID.fromString(id))).count();
			ui.text(ui.trim(g.over ? tr("group.over") : tr("group.here", here + 1, g.members.size() + 1), 66, 2), 43, 33.5, 2, DIM);
			if (calling) {
				if (button(tr("group.join", in.size()), r + 128, 30, 52, GREEN)) CallClient.dial(g, false);
			} else if (!g.over) {
				if (ui.roundButton("call", r + 122, 30, 8, GREEN, WHITE)) CallClient.dial(g, false);
				if (ui.roundButton("video", r + 143, 30, 8, GREEN, WHITE)) CallClient.dial(g, true);
			}
			if (app == App.CHAT && ui.clicked(24, 18, 78, 24)) {
				go(App.GROUP);
				return;
			}
		} else {
			UUID with = chatWith;
			friendFace(with, 24, 23, 15);
			ui.text(ui.trim(c.name, 62, 3), 43, 27, 3, INK);
			if (Link.online(with)) {
				if (ui.roundButton("call", r + 122, 30, 8, GREEN, WHITE)) CallClient.dial(with, false);
				if (ui.roundButton("video", r + 143, 30, 8, GREEN, WHITE)) CallClient.dial(with, true);
			}
		}
		if (app != App.CHAT) return; // a call has opened
		List<Store.Message> messages = g != null ? g.messages : c.messages;

		// newest at the bottom; scrolling goes back in time
		double total = 6, bottom = low(273), seen = bottom - 43, line = low(287);
		for (Store.Message m : messages) total += height(m);
		scroll = Math.clamp(scroll + ui.wheel * 16, 0, Math.max(0, total - seen));
		ui.clip(ui.left, 43, ui.full, seen);
		double y = total < seen ? 47 : bottom - total + scroll + 4;
		for (Store.Message m : List.copyOf(messages)) {
			double h = height(m);
			if (y + h > 43 && y < bottom) bubble(m, y, h);
			y += h;
		}
		ui.unclip();
		if (app != App.CHAT) return; // a photo has opened
		ui.rect(ui.left, bottom, ui.full, 47, BASE);
		if (ui.roundButton("album", 14, line, 9, PANEL, accent())) {
			pickForChat = true;
			go(App.ALBUM);
			return;
		}
		ui.round(27, line - 8, r + 106, 16, 8, FIELD);
		String shown = input.toString();
		while (ui.width(shown, 2) > r + 76) shown = shown.substring(shown.offsetByCodePoints(0, 1));
		boolean blink = System.currentTimeMillis() / 500 % 2 == 0;
		ui.text(shown.isEmpty() ? tr("write") : shown, 33, line - 3, 2, shown.isEmpty() ? DIM : INK);
		if (blink) ui.rect(33 + (shown.isEmpty() ? 0 : ui.width(shown, 2)), line - 4, 0.7, 7, accent());
		ui.center("GIF", r + 122, line - 3, 2, accent());
		if (ui.clicked(r + 113, line - 8, 20, 16)) {
			scroll = 0;
			go(App.GIFS);
			return;
		}
		if (ui.roundButton("send", r + 146, line, 10, accent(), WHITE)) sendText();
	}

	/** Width of the words of a message. */
	private static int words() {
		return ui.lie ? 200 : 104;
	}

	static double height(Store.Message m) {
		return (m.photo.isEmpty() ? 0 : Gif.is(m.photo) ? Gif.size(m.photo, 100, 80)[1] + 2 : 82) + (m.text.isEmpty() ? 0 : ui.wrap(m.text, words(), 2).size() * 8 + 8) + (m.from == null ? 11 : 20);
	}

	static void bubble(Store.Message m, double y, double h) {
		List<String> lines = m.text.isEmpty() ? List.of() : ui.wrap(m.text, words(), 2);
		double w = lines.stream().mapToDouble(s -> ui.width(s, 2)).max().orElse(0) + 14;
		double top = y;
		if (m.from != null) {
			ui.text(ui.trim(Store.nameOf(UUID.fromString(m.from)), 120, 2), 9, y, 2, accent());
			y += 9;
		}
		if (Gif.is(m.photo)) {
			double[] s = Gif.size(m.photo, 100, 80);
			double x = m.mine ? ui.w - 8 - s[0] : 8;
			ui.round(x - 1, y - 1, s[0] + 2, s[1] + 2, 3, m.mine ? accent() : FIELD);
			Gif.draw(ui, m.photo, x, y, s[0], s[1]);
			y += s[1] + 2;
		} else if (!m.photo.isEmpty()) {
			double x = m.mine ? ui.w - 68 : 8;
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
			double x = m.mine ? ui.w - 8 - w : 8;
			ui.round(x, y, w, lines.size() * 8 + 6, 5, m.mine ? accent() : FIELD);
			for (int i = 0; i < lines.size(); i++) ui.text(lines.get(i), x + 7, y + 4.5 + i * 8, 2, m.mine ? WHITE : INK);
		}
		String foot = when(m.time) + (!m.mine ? "" : " " + (m.missing != null && !m.missing.isEmpty() && group() != null && m.status != 2
				? tr("group.got", Math.max(0, group().members.size() - m.missing.size()), group().members.size()) : tr("sent." + m.status)));
		if (m.mine) ui.right(foot, ui.w - 8, top + h - 9, 2, m.status == 2 ? RED : DIM);
		else ui.text(foot, 9, top + h - 9, 2, DIM);
	}

	private static final float MAX_ZOOM = 50;

	static void setZoom(float z) {
		zoom = Math.clamp(z, 0.5F, MAX_ZOOM);
		dirty();
	}

	static void shutter() {
		if (Video.camera()) {
			Video.stop();
			return;
		}
		if (mode == VIDEO && Video.screen()) {
			toast(tr("rec.busy"));
			return;
		}
		if (shotAt == 0) shotAt = System.currentTimeMillis() + timer * 1000L;
		dirty();
	}

	private static void zooms(double zx, double zy, double gap) {
		float[] stops = {MAX_ZOOM, 10, 3, 1, 0.5F};
		ui.round(zx, zy, 15, gap * stops.length, 7, 0x70000000);
		for (int i = 0; i < stops.length; i++) {
			double y = zy + gap / 2 + i * gap;
			boolean on = Math.abs(zoom - stops[i]) < 0.05;
			ui.center(stops[i] < 1 ? ".5" : "" + (int) stops[i], zx + 7.5, y - 2, 2, on ? accent() : WHITE);
			if (ui.clicked(zx, y - gap / 2, 15, gap)) setZoom(stops[i]);
		}
	}

	private static void zoomed(double mid, double y) {
		if (Math.abs(zoom - 1) <= 0.04) return;
		ui.round(mid - 14, y, 28, 12, 6, 0x90000000);
		ui.center(String.format(java.util.Locale.ROOT, "%.1fx", zoom), mid, y + 3.5, 2, accent());
	}

	/** In a video call: left edge, top and bottom of the zoom, that is no place to look around from. */
	private static double[] zoomer;

	static void camera() {
		boolean lie = ui.lie;
		// the picture, and the middle of it; what is above and below it is at the sides of a phone that lies
		double px = lie ? 24 : 0, py = lie ? 0 : 26, pw = lie ? 232 : 160, ph = lie ? ui.h : 213, mid = px + pw / 2;
		ui.fill(0xFF000000);
		if (Lens.readyW > 0) {
			double[] b = Ui.whole(Lens.readyW, Lens.readyH, px, py, pw, ph);
			ui.live(Lens.TEXTURE, Lens.readyW, Lens.readyH, true, front(), b[0], b[1], b[2], b[3]);
		}
		if (Store.settings.grid) {
			for (int i = 1; i < 3; i++) {
				ui.rect(px + pw * i / 3, py, 0.4, ph, 0x60FFFFFF);
				ui.rect(px, py + ph * i / 3, pw, 0.4, 0x60FFFFFF);
			}
		}
		boolean film = mode == VIDEO, recording = Video.camera();
		if (!film) {
			if (option("bolt", 0, flash)) flash = !flash;
		} else if (option(Store.settings.videoSound ? "mic" : "micoff", 0, false) && !recording) {
			Store.settings.videoSound = !Store.settings.videoSound;
			Store.saveSettings();
			toast(tr(Store.settings.videoSound ? "video.mic.on" : "video.mic.off"));
		}
		if (option("moon", 1, Lens.night)) Lens.night = !Lens.night;
		if (option("timer", 2, timer > 0)) timer = timer == 0 ? 3 : timer == 3 ? 10 : 0;
		if (timer > 0) ui.text("" + timer, lie ? 17 : 89, lie ? 86 : 11, 2, accent());
		if (option("grid", 3, Store.settings.grid)) {
			Store.settings.grid = !Store.settings.grid;
			Store.saveSettings();
		}
		if (option("spark", 4, Lens.filter > 0)) {
			Lens.filter = (Lens.filter + 1) % FILTERS.length;
			toast(tr("filter." + FILTERS[Lens.filter]));
		}

		// vertical zoom scale on the right edge
		double zx = px + pw - 19, zy = lie ? 38 : 88;
		zooms(zx, zy, 18);
		zoomed(mid, lie ? 128 : 222);

		if (recording) {
			double y = lie ? 6 : 31, hint = lie ? 144 : 242;
			ui.round(mid - 23, y, 46, 13, 6.5, RED);
			ui.disc(mid - 16, y + 6.5, 2.2, System.currentTimeMillis() / 500 % 2 == 0 ? WHITE : 0x80FFFFFF);
			ui.text(Video.clock(Video.seconds()), mid - 10, y + 3.6, 2.4, WHITE);
			if (lie) ui.round(mid - 82, hint - 3, 164, 20, 6, 0x70000000);
			ui.center(ui.trim(tr("video.hand", PhoneClient.name(PhoneClient.OPEN)), 156, 2), mid, hint, 2, WHITE);
			ui.center(ui.trim(tr("video.low", PhoneClient.name(PhoneClient.LOWER), PhoneClient.name(PhoneClient.HIGHER)), 156, 1.9), mid, hint + 9, 1.9, SOFT);
		} else for (int i = 0; i < MODES.length; i++) {
			double cx = lie ? 291 : 22 + i * 38.7, y = lie ? 12 + i * 13 : 246;
			ui.center(tr("mode." + MODES[i]), cx, y, 2, i == mode ? accent() : WHITE);
			if (i == mode) ui.disc(lie ? 268 : cx, lie ? y + 2.4 : 256, 1.4, accent());
			if (ui.clicked(cx - 19, y - 4, 38, lie ? 13 : 16)) {
				mode = i;
				zoom = 1;
			}
		}

		long left = shotAt - System.currentTimeMillis();
		if (shotAt > 0 && left > 0) {
			ui.center("" + (left / 1000 + 1), mid, lie ? 62 : 110, 18, 0xE0FFFFFF);
		} else if (shotAt > 0 && film) {
			shotAt = 0;
			Video.start(false);
		} else if (shotAt > 0) {
			shotAt = 0;
			if (flash) flashUntil = System.currentTimeMillis() + 120;
			CallClient.play(SoundEvents.SPYGLASS_USE, 1.6F);
			Lens.shoot(flash, img -> {
				String name = Store.savePhoto(img, "echo_", 0.92F);
				toast(tr("saved"));
				photo = name;
			});
		}
		double sx = lie ? 291 : 80, sy = lie ? 90 : 280, ax = lie ? 264 : 16, ay = lie ? 122 : 268;
		boolean over = ui.hover(sx - 18, sy - 18, 36, 36);
		ui.ring(sx, sy, 17, 1.6, WHITE);
		if (recording) ui.round(sx - 7, sy - 7, 14, 14, 3, RED);
		else ui.disc(sx, sy, over ? 12.5 : 14, film ? RED : WHITE);
		if (ui.clicked(sx - 18, sy - 18, 36, 36)) shutter();
		if (!Store.album().isEmpty()) {
			BufferedImage last = Store.photo(Store.album().getFirst());
			if (last != null) ui.picture(last, ax, ay, 24, 24);
		}
		ui.outline(ax, ay, 24, 24, 2, WHITE);
		if (ui.clicked(ax, ay, 24, 24)) {
			pickForChat = false;
			go(App.ALBUM);
			return;
		}
		if (ui.roundButton("flip", lie ? 307 : 132, lie ? 134 : 280, 12, 0xFF303238, WHITE)) {
			if (film) videoFront = !videoFront;
			else mode = mode == 1 ? 0 : 1;
		}
	}

	private static boolean front() {
		return mode == VIDEO ? videoFront : mode == 1;
	}

	private static void film() {
		title(tr("video"), true);
		Moving m = Film.PICTURE;
		// the buttons are under the picture, or beside it
		boolean lie = ui.lie;
		double x = lie ? 88 : 2, y = lie ? 18 : 46, w = lie ? 230 : 156, h = lie ? 126 : 208, line = lie ? 152 : 262, from = x + 32, length = w - 64;
		ui.rect(x, y, w, h, 0xFF000000);
		if (m.w > 0) {
			double k = Math.min(w / m.w, h / m.h);
			ui.live(m.id, m.w, m.h, false, false, x + (w - m.w * k) / 2, y + (h - m.h * k) / 2, m.w * k, m.h * k);
		} else ui.center(tr(Film.broken ? "video.broken" : "photo_loading"), x + w / 2, y + h / 2 - 2, 2, WHITE);
		double part = Film.total == 0 ? 0 : (Film.at + 1.0) / Film.total;
		ui.round(from, line, length, 2.4, 1.2, FIELD);
		ui.round(from, line, length * part, 2.4, 1.2, accent());
		ui.disc(from + length * part, line + 1.2, 3, accent());
		ui.text(Video.clock(Film.at / Video.FPS), x + 4, line - 1.2, 2, DIM);
		ui.right(Video.clock(Film.total / Video.FPS), x + w - 4, line - 1.2, 2, DIM);
		if (ui.clicked(from - 4, line - 6, length + 8, 14)) Film.seek((ui.mouseX - from) / length);
		if (ui.clicked(x, y, w, h) || ui.roundButton(Film.playing ? "pause" : "play", lie ? 44 : 80, lie ? 66 : 285, 12, accent(), WHITE)) Film.toggle();
		if (ui.roundButton("folder", lie ? 24 : 30, lie ? 100 : 285, 11, PANEL, INK)) net.minecraft.util.Util.getPlatform().openPath(Store.videoDir());
		if (ui.roundButton(Store.settings.media == 0 ? "speakeroff" : "speaker", lie ? 24 : 122, lie ? 132 : 30, lie ? 11 : 9, PANEL, INK)) volume(0);
		if (ui.roundButton("insta", lie ? 64 : 145, lie ? 132 : 30, lie ? 11 : 9, 0xFFB8476B, WHITE)) {
			InstaUi.asStory = false;
			go(App.IPOST);
			return;
		}
		if (ui.roundButton("trash", lie ? 64 : 130, lie ? 100 : 285, 11, deleteAsked ? RED : PANEL, INK)) {
			if (deleteAsked) {
				Film.close();
				Store.deletePhoto(photo);
				go(App.ALBUM);
			} else {
				deleteAsked = true;
				toast(tr("press_again"));
			}
		}
	}

	/** One of the five switches of the camera: at the top, or at the left. */
	private static boolean option(String icon, int i, boolean on) {
		double cx = ui.lie ? 9 : 16 + i * 32, cy = ui.lie ? 28 + i * 30 : 13;
		ui.icon(icon, cx, cy, 3, on ? accent() : WHITE);
		return ui.clicked(cx - 14, cy - 10, 28, 20);
	}

	static void album() {
		title(tr(pickForChat || pickForInsta ? "choose_photo" : "app.album"), true);
		List<String> all = Store.album().stream().filter(n -> !Store.isVideo(n) || !pickForChat).toList();
		if (all.isEmpty()) empty("no_photos");
		int cols = ui.lie ? 6 : 3, rows = (all.size() + cols - 1) / cols;
		double y0 = list(43, 298, rows * 53 + 4);
		for (int i = 0; i < all.size(); i++) {
			double x = 2 + i % cols * 52.5, y = y0 + 3 + i / cols * 53;
			if (y < -10 || y > 298) continue;
			BufferedImage img = Store.photo(all.get(i));
			ui.rect(x, y, 51, 51, FIELD);
			if (img != null) ui.picture(img, x, y, 51, 51);
			boolean film = Store.isVideo(all.get(i));
			if (film) {
				ui.disc(x + 25.5, y + 25.5, 9, 0x90000000);
				ui.icon("play", x + 26.5, y + 25.5, 3, WHITE);
			}
			if (ui.hover(x, y, 51, 51)) ui.outline(x, y, 50.5, 50.5, 1, accent());
			if (ui.clicked(x, y, 51, 51) && (img != null || film)) {
				ui.unclip();
				if (film && !pickForInsta) {
					photo = all.get(i);
					go(App.FILM);
				} else if (pickForInsta) {
					pickForInsta = false;
					photo = all.get(i);
					go(App.IPOST);
				} else if (pickForChat) {
					pickForChat = false;
					go(App.CHAT);
					say("", all.get(i));
				} else {
					photo = all.get(i);
					photoBack = App.ALBUM;
					go(App.PHOTO);
				}
				return;
			}
		}
	}

	/** The GIFs of this phone, and two ways to bring others in. */
	static void gifs() {
		title("GIF", true);
		double half = ui.w / 2;
		if (Gif.busy) ui.center(tr("gif.wait"), half, 50, 2.2, DIM);
		else if (button(tr("gif.file"), half - 37, 53, 68, accent())) Gif.choose();
		else if (button(tr("gif.paste"), half + 37, 53, 68, FIELD)) Gif.paste(Minecraft.getInstance().keyboardHandler.getClipboard());
		List<String> all = List.copyOf(Gif.all());
		if (all.isEmpty()) {
			double y = ui.lie ? 90 : 130;
			for (String s : ui.wrap(tr("gif.none"), 130, 2.2)) ui.center(s, half, y += 10, 2.2, DIM);
			return;
		}
		int cols = ui.lie ? 4 : 2;
		double y0 = list(66, 298, (all.size() + cols - 1) / cols * 77 + 4);
		for (int i = 0; i < all.size(); i++) {
			double x = 5 + i % cols * 76, y = y0 + 3 + i / cols * 77;
			if (y < -10 || y > 298) continue;
			double[] s = Gif.size(all.get(i), 70, 70);
			ui.round(x, y, 74, 74, 5, ui.hover(x, y, 74, 74) ? HOVER : PANEL);
			Gif.draw(ui, all.get(i), x + 37 - s[0] / 2, y + 37 - s[1] / 2, s[0], s[1]);
			if (y + 74 > 66 && ui.clicked(x, Math.max(66, y), 74, 74 + Math.min(0, y - 66))) {
				ui.unclip();
				go(App.CHAT);
				say("", all.get(i));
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
		boolean lie = ui.lie;
		double bx = lie ? 88 : 2, by = lie ? 18 : 48, bw = lie ? 230 : 156, bh = lie ? 143 : 208;
		double s = Math.min(bw / img.getWidth(), bh / img.getHeight()), w = img.getWidth() * s, h = img.getHeight() * s;
		ui.picture(img, bx + (bw - w) / 2, by + (bh - h) / 2, w, h);
		boolean received = photo.startsWith("in_");
		if (!received && ui.roundButton("insta", lie ? 64 : 145, lie ? 112 : 30, lie ? 13 : 9, 0xFFB8476B, 0xFFFFFFFF)) {
			InstaUi.asStory = false;
			go(App.IPOST);
			return;
		}
		if (ui.roundButton("send", lie ? 24 : 30, lie ? 74 : 278, 13, accent(), WHITE)) {
			go(App.SEND);
			return;
		}
		if (ui.roundButton("wall", lie ? 64 : 80, lie ? 74 : 278, 13, PANEL, INK)) {
			Store.settings.wallpaperPhoto = photo;
			Store.saveSettings();
			toast(tr("wallpaper_set"));
		}
		if (received) {
			if (ui.roundButton("album", lie ? 24 : 130, lie ? 112 : 278, 13, PANEL, INK)) {
				Store.savePhoto(img, "echo_", 0.92F);
				toast(tr("saved"));
			}
		} else if (ui.roundButton("trash", lie ? 24 : 130, lie ? 112 : 278, 13, deleteAsked ? RED : PANEL, INK)) {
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
		List<Talk> all = talks();
		all.removeIf(t -> t.group != null && t.group.over);
		if (all.isEmpty()) empty("nobody");
		double first = list(43, 298, lines(all.size()) * 28);
		for (int i = 0; i < all.size(); i++) {
			Talk t = all.get(i);
			double y = cell(i, first, 28);
			if (y > 15 && y < 298) {
				if (ui.hover(0, y, 160, 28)) ui.rect(0, y, 160, 28, HOVER);
				t.face(10, y + 6, 16);
				ui.text(ui.trim(t.name(), 90, 3), 34, y + 10, 3, INK);
				ui.icon("send", 146, y + 14, 2, accent());
				if (ui.clicked(0, y, 160, 28)) {
					ui.unclip();
					if (t.group != null) post(t.group, "", photo);
					else post(t.person.id, "", photo);
					go(App.PHOTO);
					toast(tr("sent_to", t.name()));
					return;
				}
			}
		}
	}

	static void clockApp() {
		title(tr("app.clock"), true);
		Minecraft mc = Minecraft.getInstance();
		long t = mc.level == null ? 0 : Math.floorMod(mc.level.getDayTime(), 24000L);
		double hour = (t / 1000.0 + 6) % 24;
		boolean day = hour >= 6 && hour < 18;
		ui.fit(60, 192, 0, 38);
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

		ui.fit(200, 282, 160, 30);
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
		rows = list(44, 296, (Admin.mine() ? 80 : 56) + lines(ROWS) * 26) + 2;
		ui.round(8, rows, 144, lines(ROWS) * 26, 10, PANEL);
		if (ui.lie) ui.round(168, rows, 144, ROWS / 2 * 26, 10, PANEL);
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
		if (row(7, "mic", 0xFFE8743B, "audio", s.microphone.isEmpty() ? tr("audio.system") : s.microphone)) {
			audioBack = App.SETTINGS;
			go(App.AUDIO);
			return;
		}
		if (row(8, "in", 0xFF2BA7A0, "updates", Updates.waiting() ? tr("update.available", Updates.version()) : tr("update.mode." + Math.clamp(s.updates, 0, 2)))) {
			go(App.UPDATE);
			return;
		}
		if (row(9, "phone", 0xFF5E8BA8, "model", Phones.now().name())) {
			go(App.MODEL);
			return;
		}
		if (row(10, "spark", s.back == 0 ? 0xFF7A4FE0 : 0xFF000000 | s.back, "color", tr(s.back == 0 && s.frame == 0 ? "color.own" : "color.chosen"))) {
			go(App.COLOR);
			return;
		}
		if (row(11, "rec", RED, "record", tr(Video.screen() ? "rec.stop" : "rec.how"))) {
			record(App.HOME);
			return;
		}
		if (row(12, "share", GREEN, "share", tr(CallClient.sharing ? "share.stop" : "share.how"))) {
			CallClient.toggleShare();
			return;
		}
		if (row(13, "lock", 0xFF3A3C44, "code", tr("code.change"))) {
			go(App.CODE);
			Account.startChange();
			return;
		}
		if (row(16, "theme", 0xFFB8476B, "font", fontName(s.font))) {
			go(App.FONT);
			return;
		}
		if (row(17, "speaker", 0xFF7A4FE0, "voice", s.aiVoice.isEmpty() ? tr("ai.usual") : s.aiVoice)) {
			Ai.voiceBack = App.SETTINGS;
			go(App.VOICE);
			return;
		}
		if (row(18, "rec", GREEN, "music", tr(s.musicPc ? "music.pc" : "music.phone"))) Tunes.swap();
		if (row(19, "share", 0xFF2BA7A0, "screen", tr(s.showScreen ? "screen.on" : "screen.off"))) {
			s.showScreen = !s.showScreen;
			changed = true;
		}
		if (row(15, "lock", 0xFF5E8BA8, "lockeach", tr(s.lockEach ? "lock.each" : "lock.once"))) {
			s.lockEach = !s.lockEach;
			changed = true;
		}
		if (row(14, "flip", 0xFF5557E0, "turn", tr(wide() ? "turn.lies" : "turn.stands", PhoneClient.name(PhoneClient.TURN)))) turn();
		ui.shift(0, 0);
		if (changed) Store.saveSettings();
		double y = rows + lines(ROWS) * 26 + 6, mid = ui.w / 2;
		ui.center("Resurgence Phone " + VERSION, mid, y, 2.2, INK);
		ui.center(tr("private_note"), mid, y + 11, 2, DIM);
		if (!s.secrets.isEmpty()) ui.center(tr("secret.found", s.secrets.size(), Fx.SECRETS.size()), mid, y + 22, 2, 0xFFE0A21B);
		if (Admin.mine() && button("Admin", mid, y + 42, 70, 0xFF3A3C44)) {
			Admin.open();
			return;
		}
		if (ui.clicked(mid - 60, y - 6, 120, 14) && !Fx.has("builder")) {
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

	private static final int ROWS = 20;
	private static int taps;
	private static final String VERSION = net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer(dev.resurgence.phone.ResurgencePhone.ID)
			.map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("");

	static boolean row(int i, String icon, int color, String key, String value) {
		double y = cell(i, rows, 26);
		if (ui.hover(8, y, 144, 26)) ui.round(9, y + 1, 142, 24, 9, HOVER);
		ui.app(15, y + 5, 16, 16, 5, color);
		ui.icon(icon, 23, y + 13, 3.4, WHITE);
		ui.text(tr("set." + key), 38, y + 5.5, 2.2, INK);
		ui.text(ui.trim(value, 96, 2), 38, y + 15.6, 2, DIM);
		ui.icon("right", 143, y + 13, 2, DIM);
		if (i > (ui.lie ? 1 : 0)) ui.rect(38, y, 108, 0.4, LINE);
		return ui.clicked(8, y, 144, 26);
	}

	/** Top of the rows of the settings. */
	private static double rows;

	/** The new version of the mod, and what to do with the next ones. */
	private static void update() {
		title(tr("update.title"), true);
		Store.Settings s = Store.settings;
		Updates.State now = Updates.state;
		boolean there = !Updates.version().isEmpty();
		ui.fit(46, 178, 0, 40);
		ui.round(8, 46, 144, 132, 10, PANEL);
		ui.center(there ? "Resurgence Phone " + Updates.version() : tr(now == Updates.State.LOOKING ? "update.looking" : now == Updates.State.FAILED ? "update.failed" : "update.latest"), 80, 55, 2.4, INK);
		ui.center(tr("update.yours", VERSION), 80, 67, 2, DIM);
		List<String> news = ui.wrap(Updates.news(), 128, 2);
		for (int i = 0; i < Math.min(6, news.size()); i++) ui.text(news.get(i), 16, 82 + i * 9, 2, INK);
		switch (now) {
			case FOUND, FAILED -> {
				if (!there) {
					if (small(tr("update.look"), 38, 158, 84, accent())) Updates.look();
				} else {
					if (now == Updates.State.FAILED) ui.center(tr("update.failed"), 80, 146, 2, RED);
					if (small(tr("update.download"), 14, 158, 64, accent())) Updates.download();
					if (small(tr("update.skip"), 82, 158, 64, FIELD)) {
						s.skipped = Updates.version();
						Store.saveSettings();
						go(App.SETTINGS);
						return;
					}
				}
			}
			case LOADING -> ui.center(tr("update.loading"), 80, 162, 2, accent());
			case READY -> {
				ui.center(tr("update.ready"), 80, 156, 2, GREEN);
				ui.center(tr("update.ready2"), 80, 166, 2, GREEN);
			}
			case NONE -> {
				if (small(tr("update.look"), 38, 158, 84, accent())) Updates.look();
			}
			case LOOKING -> {}
		}
		ui.fit(188, 262, 160, 40);
		ui.text(tr("update.next"), 12, 190, 2.2, INK);
		ui.round(8, 202, 144, 57, 8, PANEL);
		for (int i = 0; i < 3; i++) {
			double y = 202 + i * 19;
			if (ui.hover(8, y, 144, 19)) ui.round(9, y + 1, 142, 17, 7, HOVER);
			if (i > 0) ui.rect(14, y, 132, 0.4, LINE);
			boolean on = s.updates == i;
			ui.text(tr("update.mode." + i), 14, y + 6.2, 2, on ? INK : DIM);
			if (on) ui.disc(142, y + 9.5, 3, accent());
			else ui.ring(142, y + 9.5, 3, 0.8, DIM);
			if (ui.clicked(8, y, 144, 19)) {
				s.updates = i;
				Store.saveSettings();
				if (i == Updates.ALONE && Updates.waiting() && Updates.mine() != null) Updates.download();
			}
		}
	}

	/** Which phone it is: seen from behind, as in a shop. */
	private static void model() {
		title(tr("set.model"), true);
		for (int i = 0; i < Phones.ALL.length; i++) {
			Phones.Model m = Phones.ALL[i];
			double x = ui.lie ? 5 + i * 52 : 5 + i % 3 * 51, y = ui.lie ? 43 : 46 + i / 3 * 122, w = 40 * m.size(), h = 80 * m.size();
			boolean on = m == Phones.now();
			ui.round(x, y, 48, 118, 7, on ? accent() : ui.hover(x, y, 48, 118) ? FIELD : PANEL);
			BufferedImage img = back(m, Store.settings.back);
			if (img != null) {
				int n = img.getWidth();
				double left = x + 24 - w / 2 - (m.fold() ? 3 : 0), top = y + 45 - h / 2;
				if (m.fold()) ui.round(left + 6, top + 1, w, h - 2, m.corner() * 0.4, 0xFF08090C); // the other half
				ui.cut(img, n * 17 / 32, 0, n * 15 / 32, n, left, top, w, h, m.corner() * 0.4);
			}
			List<String> name = ui.wrap(m.name(), 44, 2);
			for (int j = 0; j < name.size(); j++) ui.center(name.get(j), x + 24, y + 101 - name.size() * 4 + j * 8, 2, on ? WHITE : INK);
			if (ui.clicked(x, y, 48, 118) && !on) {
				Store.settings.model = m.key();
				Store.saveSettings();
				CallClient.play(SoundEvents.NOTE_BLOCK_BIT.value(), 1.6F);
			}
		}
		if (Phones.now().fold()) ui.center(tr("model.fold"), ui.lie ? 220 : 80, ui.lie ? 28 : 292, 2, DIM);
	}

	private static final java.util.Map<String, BufferedImage> TINTED = new java.util.HashMap<>();

	/** The back of a phone in these colours, as a picture. */
	private static BufferedImage back(Phones.Model m, int color) {
		if (color == 0) return Pictures.own(m.body());
		BufferedImage plain = Pictures.own(m.body() + "_plain");
		if (plain == null) return null;
		if (TINTED.size() > 30) TINTED.clear();
		return TINTED.computeIfAbsent(m.key() + color, k -> {
			int w = plain.getWidth(), h = plain.getHeight();
			BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
			for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
				int p = plain.getRGB(x, y), c = 0;
				for (int s = 16; s >= 0; s -= 8) c |= (p >> s & 255) * (color >> s & 255) / 255 << s;
				out.setRGB(x, y, c);
			}
			return out;
		});
	}

	/** The colours of the back and of the frame. */
	private static void color() {
		title(tr("set.color"), true);
		Phones.Model m = Phones.now();
		Store.Settings s = Store.settings;
		double w = 50 * m.size(), h = 100 * m.size(), r = m.corner() * 0.5;
		boolean plain = s.back != 0 || s.frame != 0;
		ui.round(80 - w / 2 - 2, 98 - h / 2 - 2, w + 4, h + 4, r + 2, 0xFF000000 | m.frame(s.frame));
		BufferedImage img = back(m, plain ? m.back(s.back) : 0);
		if (img != null) ui.cut(img, img.getWidth() * 17 / 32, 0, img.getWidth() * 15 / 32, img.getHeight(), 80 - w / 2, 98 - h / 2, w, h, r);
		ui.shift(160, 0);
		int b = swatches("color.back", ui.lie ? 24 : 156, s.back, m.back(0)), f = swatches("color.frame", ui.lie ? 95 : 228, s.frame, m.frame(0));
		if (b < 0 && f < 0) return;
		if (b >= 0) s.back = Phones.COLORS[b];
		if (f >= 0) s.frame = Phones.COLORS[f];
		Store.saveSettings();
		CallClient.play(SoundEvents.NOTE_BLOCK_BIT.value(), 1.6F);
	}

	/** Returns the one just chosen, or -1. */
	private static int swatches(String key, double y, int chosen, int own) {
		ui.text(tr(key), 12, y, 2.2, INK);
		ui.round(8, y + 11, 144, 52, 9, PANEL);
		int out = -1;
		for (int i = 0; i < Phones.COLORS.length; i++) {
			int c = Phones.COLORS[i];
			double cx = 20 + i % 8 * 17.2, cy = y + 24 + i / 8 * 26;
			if (c == chosen) ui.ring(cx, cy, 8.6, 1, accent());
			ui.disc(cx, cy, 6.6, LINE | 0x40000000);
			ui.disc(cx, cy, 6, 0xFF000000 | (i == 0 ? own : c));
			if (i == 0) ui.icon("phone", cx, cy, 1.8, WHITE);
			if (ui.clicked(cx - 8.6, cy - 12, 17.2, 24)) out = i;
		}
		return out;
	}

	private static String fontName(String key) {
		return key.isEmpty() ? tr("font.usual") : key.equals(SmoothFont.GAME) ? "Minecraft" : key;
	}

	/** The letters of the whole phone, each written with itself. */
	private static void font() {
		title(tr("set.font"), true);
		List<SmoothFont.Sample> all = SmoothFont.samples;
		if (all.isEmpty()) empty("font.looking");
		String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
		double first = list(43, 298, lines(all.size()) * 34);
		for (int i = 0; i < all.size(); i++) {
			SmoothFont.Sample f = all.get(i);
			double y = cell(i, first, 34);
			if (y < 9 || y > 298) continue;
			boolean on = f.key().equals(Store.settings.font);
			ui.round(8, y + 1, 144, 31, 8, ui.hover(8, y, 144, 34) ? FIELD : PANEL);
			ui.text(time, 15, y + 10, 5, INK, f.font());
			ui.text(ui.trim(fontName(f.key()), 62, 2.2), 72, y + 13.6, 2.2, on ? accent() : INK, f.font());
			if (on) ui.disc(144, y + 16.5, 3, accent());
			if (ui.clicked(8, y, 144, 34) && !on) {
				Store.settings.font = f.key();
				Store.saveSettings();
				SmoothFont.use(f.key());
			}
		}
		ui.unclip();
	}

	private static App audioBack = App.SETTINGS;

	/** Which microphone and speaker the calls use, with a way to try both. */
	private static void audio() {
		title(tr("audio.title"), true);
		Store.Settings s = Store.settings;
		List<String> mics = Devices.microphones, outs = Devices.speakers;
		double y = list(44, 296, ui.lie ? 78 + (Math.max(mics.size(), outs.size()) + 1) * 19 : 150 + (mics.size() + outs.size() + 2) * 19), top = y;
		ui.text(tr("audio.microphone"), 12, y + 2, 2.2, INK);
		String mic = devices(mics, s.microphone, y += 13);
		if (mic != null) {
			s.microphone = mic;
			Store.saveSettings();
		}
		y += (mics.size() + 1) * 19 + 5;
		boolean on = Devices.test != Devices.Test.OFF;
		ui.round(8, y, 144, 36, 8, PANEL);
		double loud = level(Devices.level), gate = level(Devices.QUIET);
		boolean heard = Devices.level > Devices.QUIET;
		ui.round(14, y + 7, 78, 6, 3, FIELD);
		if (on && loud > 0) ui.round(14, y + 7, Math.max(6, 78 * loud), 6, 3, heard ? GREEN : DIM);
		ui.rect(14 + 78 * gate, y + 5.5, 0.8, 9, INK);
		if (small(tr(on ? "stop" : "audio.try"), 98, y + 3, 48, on ? RED : accent())) {
			if (on) Devices.stop();
			else Devices.listen();
		}
		String says = switch (Devices.test) {
			case OFF -> "audio.hint";
			case STARTING -> "audio.starting";
			case LISTENING -> heard ? "audio.heard" : "audio.quiet";
			case SILENT -> "audio.blocked";
			case MISSING -> "no_microphone";
		};
		ui.text(ui.trim(tr(says), 132, 2), 14, y + 24, 2, Devices.test == Devices.Test.SILENT || Devices.test == Devices.Test.MISSING ? RED : DIM);
		y += 40;
		if (ui.lie) {
			ui.shift(160, 0);
			y = top;
		}
		ui.round(8, y, 144, 20, 8, PANEL);
		ui.text(tr("audio.boost"), 14, y + 6.6, 2, INK);
		if (small(s.boost + "%", 98, y + 3, 48, FIELD)) {
			int next = 0;
			while (next < Devices.BOOST.length && Devices.BOOST[next] <= s.boost) next++;
			s.boost = Devices.BOOST[next % Devices.BOOST.length];
			Store.saveSettings();
		}
		y += 29;
		ui.text(tr("audio.speaker"), 12, y + 2, 2.2, INK);
		String out = devices(outs, s.speaker, y += 13);
		if (out != null) {
			s.speaker = out;
			Store.saveSettings();
		}
		y += (outs.size() + 1) * 19 + 5;
		if (small(tr("audio.play"), 44, y, 72, accent())) Devices.chime();
		ui.unclip();
	}

	/** Loudness as the ear feels it, from 0 to 1. */
	private static double level(double v) {
		return v < 10 ? 0 : Math.min(1, Math.log10(v / 10) / 3);
	}

	private static boolean small(String text, double x, double y, double w, int back) {
		ui.round(x, y, w, 14, 7, back);
		ui.center(ui.trim(text, w - 6, 2), x + w / 2, y + 4, 2, back == FIELD ? INK : WHITE);
		return ui.clicked(x, y, w, 14);
	}

	/** The name just chosen, empty for the choice of the system, or null. */
	private static String devices(List<String> names, String chosen, double y) {
		String out = null;
		ui.round(8, y, 144, (names.size() + 1) * 19, 8, PANEL);
		boolean gone = !chosen.isEmpty() && !names.contains(chosen);
		for (int i = 0; i <= names.size(); i++, y += 19) {
			String name = i == 0 ? "" : names.get(i - 1);
			boolean on = name.equals(chosen) || gone && i == 0;
			if (ui.hover(8, y, 144, 19)) ui.round(9, y + 1, 142, 17, 7, HOVER);
			if (i > 0) ui.rect(14, y, 132, 0.4, LINE);
			ui.text(ui.trim(i == 0 ? tr("audio.system") : name, 116, 2), 14, y + 6.2, 2, on ? INK : DIM);
			if (on) ui.disc(142, y + 9.5, 3, accent());
			else ui.ring(142, y + 9.5, 3, 0.8, DIM);
			if (ui.clicked(8, y, 144, 19)) out = name;
		}
		return out;
	}

	static void call() {
		if (!CallClient.active()) {
			go(App.HOME);
			return;
		}
		boolean incoming = CallClient.state == CallClient.State.INCOMING, connected = CallClient.state == CallClient.State.CONNECTED;
		boolean mine = CallClient.camera && Lens.readyW > 0 && Lens.wanted;
		boolean many = CallClient.group != null;
		CallClient.Party other = CallClient.other();
		boolean theirs = connected && other != null && other.camera && other.film().w > 0, lie = ui.lie;
		double mid = ui.w / 2, faceY = lie ? 76 : 140;
		silencers.clear();
		if (theirs) {
			ui.fill(0xFF000000);
			double[] b = Ui.whole(other.film().w, other.film().h, ui.left, 0, ui.full, ui.h);
			ui.live(other.film().id, other.film().w, other.film().h, false, false, b[0], b[1], b[2], b[3]);
		} else if (mine && !connected) {
			ui.live(Lens.TEXTURE, Lens.readyW, Lens.readyH, true, Lens.front, ui.left, 0, ui.full, ui.h);
		} else {
			ui.gradient(ui.left, 0, ui.full, ui.h, 0xFF14161D, 0xFF39405A);
			double phase = System.currentTimeMillis() % 1600 / 1600.0;
			if (!connected) for (int i = 0; i < 3; i++) {
				double r = 30 + (phase + i) / 3 * 60;
				ui.ring(mid, faceY, r, 1.5, (int) (0x90 * (1 - (r - 30) / 60)) << 24 | accent() & 0xFFFFFF);
			}
			if (many && connected) tiles(mine);
			else if (many) groupFace(mid - 24, faceY - 24, 48);
			else friendFace(CallClient.peer, mid - 24, faceY - 24, 48);
		}
		if (!lie || !many) ui.gradient(ui.left, 0, ui.full, lie ? 44 : 60, 0xB0000000, 0);
		ui.gradient(ui.left, ui.h - (lie ? 62 : 110), ui.full, lie ? 62 : 110, 0, 0xC0000000);
		String line = connected ? CallClient.clock() + (many ? "  " + tr("group.count", CallClient.parties.size() + 1) : "") : tr(incoming ? many ? "group.calls_you" : "calling_you" : "ringing");
		if (lie) { // on the line of the clock: the pictures need the height
			String name = ui.trim(CallClient.name, 90, 2.6);
			double x = 50 + ui.width(name, 2.6);
			ui.text(name, 42, 6, 2.6, WHITE);
			ui.disc(x, 9, 2, connected ? GREEN : accent());
			ui.text(line, x + 5, 6.6, 2.2, WHITE);
		} else {
			ui.text(ui.trim(CallClient.name, 92, 4), 10, 24, 4, WHITE);
			ui.disc(13, 41.4, 2, connected ? GREEN : accent());
			ui.text(line, 18, 39, 2.2, WHITE);
		}
		if (connected && other != null) {
			double y = lie ? 20 : 50;
			for (String key : new String[] {other.muted ? "peer_muted" : "", CallClient.silenced.contains(other.id) ? "silence.you" : "", other.deaf.contains(CallClient.me()) ? "silence.me" : ""}) {
				if (key.isEmpty()) continue;
				String said = tr(key);
				ui.round(8, y, ui.width(said, 2) + 10, 10, 5, 0xA0000000);
				ui.text(said, 13, y + 2.8, 2, WHITE);
				y += 12;
			}
		}

		if (connected && mine && !many) {
			double w = lie ? 72 : 40, h = lie ? 40 : 72, x = ui.w - 8 - w;
			ui.rect(x - 1, 21, w + 2, h + 2, accent());
			ui.live(Lens.TEXTURE, Lens.readyW, Lens.readyH, true, Lens.front, x, 22, w, h);
		}
		if (incoming) {
			double y = low(262) + (lie ? 2 : 0);
			if (ui.roundButton("hang", mid - 36, y, 19, RED, WHITE)) CallClient.hangup();
			if (ui.roundButton(CallClient.video ? "video" : "call", mid + 36, y, 19, GREEN, WHITE)) CallClient.accept();
			ui.center(tr("decline"), mid - 36, y + 23, 2, WHITE);
			ui.center(tr("accept"), mid + 36, y + 23, 2, WHITE);
			return;
		}
		zoomer = null;
		if (mine) {
			// in a group the pictures of the others are there: the wheel zooms
			if (!many) {
				double zy = lie ? 64 : 98, gap = lie ? 12.5 : 18;
				zoomer = new double[] {ui.w - 23, zy, zy + gap * 5};
				zooms(ui.w - 23, zy, gap);
			}
			zoomed(mid, lie ? 106 : 196);
		}
		double side = lie ? 138 : 236, near = lie ? 138 : 246;
		if (control(CallClient.muted ? "micoff" : "mic", "mute", mid - 64, side, CallClient.muted)) CallClient.toggleMute();
		if (control("speaker", "speaker", mid - 34, near, CallClient.speaker)) CallClient.toggleSpeaker();
		if (control(CallClient.camera ? "video" : "videooff", "camera", mid + 34, near, CallClient.camera)) CallClient.camera = !CallClient.camera;
		if (control("flip", "flip", mid + 64, side, false)) {
			Lens.front = !Lens.front;
			zoom = 1;
		}
		if (ui.roundButton("hang", mid, lie ? 142 : 262, 18, RED, WHITE)) {
			CallClient.hangup();
			return;
		}
		// in a row over the others, or at both ends of them
		boolean alone = connected && other != null;
		double[] at = lie ? new double[] {14, 40, 280, 306} : alone ? new double[] {44, 68, 92, 116} : new double[] {56, 80, 0, 104};
		double small = lie ? 142 : 222;
		if (connected && ui.roundButton("share", at[1], small, 10, CallClient.sharing ? RED : GLASS, WHITE)) {
			CallClient.toggleShare();
		}
		if (alone) {
			boolean off = CallClient.silenced.contains(other.id);
			if (ui.roundButton(off ? "speakeroff" : "speaker", at[2], small, 10, off ? RED : GLASS, WHITE)) CallClient.silence(other.id);
		}
		if (ui.roundButton("gear", at[3], small, 10, GLASS, WHITE)) {
			audioBack = App.CALL;
			go(App.AUDIO);
			return;
		}
		if (ui.roundButton("message", at[0], small, 10, GLASS, WHITE)) {
			Store.Group g = Store.book.groups.get(CallClient.group);
			if (g != null) chat(g);
			else chat(CallClient.peer);
		}
	}

	/** Where the buttons are that silence somebody in the call of a group: they lie on the pictures. */
	private static final List<double[]> silencers = new ArrayList<>();

	/** Everybody in the call of a group, this player last. */
	private static void tiles(boolean mine) {
		List<CallClient.Party> all = List.copyOf(CallClient.parties.values());
		int n = all.size() + 1, cols = ui.lie ? n > 4 ? 3 : n > 3 ? 2 : n : n > 2 ? 2 : 1, rows = (n + cols - 1) / cols;
		double line = ui.w - 8, room = ui.lie ? 104 : 156, w = (line - (cols - 1) * 3) / cols, h = (room - (rows - 1) * 3) / rows;
		for (int i = 0; i < n; i++) {
			CallClient.Party p = i < n - 1 ? all.get(i) : null;
			// the last one takes the rest of the line
			double x = 4 + i % cols * (w + 3), y = (ui.lie ? 18 : 54) + i / cols * (h + 3), tw = i == n - 1 ? line + 4 - x : w;
			ui.rect(x, y, tw, h, 0xFF23262F);
			if (p == null ? mine : p.camera && p.film().w > 0) {
				if (p == null) ui.live(Lens.TEXTURE, Lens.readyW, Lens.readyH, true, Lens.front, x, y, tw, h);
				else ui.live(p.film().id, p.film().w, p.film().h, false, false, x, y, tw, h);
			} else {
				double s = Math.min(30, h * 0.5);
				UUID game = p == null ? Minecraft.getInstance().getUser().getProfileId() : Store.gameOf(p.id);
				face(game, x + tw / 2 - s / 2, y + h / 2 - s / 2 - 3, s);
			}
			boolean quiet = p == null ? CallClient.muted : p.muted;
			String name = ui.trim(p == null ? tr("group.you") : Store.nameOf(p.id), tw - 20, 2);
			double nw = ui.width(name, 2) + (quiet ? 15 : 7);
			ui.round(x + 2, y + h - 12, nw, 10, 5, 0xA0000000);
			ui.text(name, x + 5.5, y + h - 9.4, 2, WHITE);
			if (quiet) ui.icon("micoff", x + nw - 3.5, y + h - 7, 1.8, RED);
			// who does not hear this one, and the button for us
			List<String> deaf = CallClient.deafTo(p == null ? CallClient.me() : p.id);
			if (!deaf.isEmpty()) {
				String who = ui.trim(p == null ? tr("silence.by", String.join(", ", deaf)) : "" + deaf.size(), tw - (p == null ? 14 : 34), 1.9);
				ui.round(x + 2, y + 2, ui.width(who, 1.9) + 14, 10, 5, 0xA0000000);
				ui.icon("speakeroff", x + 7.5, y + 7, 1.8, SOFT);
				ui.text(who, x + 12.5, y + 4.6, 1.9, WHITE);
			}
			if (p == null) continue;
			boolean off = CallClient.silenced.contains(p.id);
			silencers.add(new double[] {x + tw - 10, y + 10});
			if (ui.roundButton(off ? "speakeroff" : "speaker", x + tw - 10, y + 10, 7.5, off ? RED : 0xB0202228, WHITE)) CallClient.silence(p.id);
		}
	}

	static boolean control(String icon, String key, double cx, double cy, boolean on) {
		boolean hit = ui.roundButton(icon, cx, cy, 12, on ? WHITE : GLASS, on ? 0xFF16171A : WHITE);
		ui.center(tr("ctl." + key), cx, cy + 15, 2, WHITE);
		return hit;
	}
}
