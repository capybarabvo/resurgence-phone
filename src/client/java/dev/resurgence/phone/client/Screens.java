package dev.resurgence.phone.client;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;

/** The screen on the phone in the hand, as the friends who stand near see it. It goes straight to them, never to the server. Main thread only. */
final class Screens {
	private Screens() {}

	/** Instead of a picture: the player shows nothing, or something private is open. */
	private static final byte OFF = 0, HIDDEN = 1, PICTURE = 2;
	/** Blocks from which the screen can be seen, and from which its details can. */
	private static final double FAR = 24, CLOSE = 5;
	private static final int MAX = 60_000;
	private static final long AGAIN = 3_000_000_000L, SILENCE = 10_000;
	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Resurgence Phone screens");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		return t;
	});

	// ---- ours ----

	private static List<UUID> seers = List.of();
	private static byte kind;
	private static long due, last, stamp;
	private static boolean encoding;
	/** For the tests. */
	static long sent, bytes, shown;

	/** Every frame of the game. */
	static void send() {
		long now = System.nanoTime();
		if (now < due) return;
		if (encoding && now - last < 2_000_000_000L) return; // a picture of the camera can be lost when its size changes
		due = now + 50_000_000L;
		Minecraft mc = Minecraft.getInstance();
		double near = FAR;
		boolean bridged = false;
		int slow = 0;
		List<UUID> to = new ArrayList<>();
		if (mc.level != null && mc.player != null && PhoneView.usingNow() > 0) {
			for (Map.Entry<String, Store.Contact> e : Store.book.contacts.entrySet()) {
				Store.Contact c = e.getValue();
				if (c.phone < 3 || c.game == null) continue;
				Player p = mc.level.getPlayerByUUID(c.game);
				if (p == null || p == mc.player || p.distanceTo(mc.player) > FAR) continue;
				UUID id = UUID.fromString(e.getKey());
				if (!Link.online(id)) continue;
				to.add(id);
				near = Math.min(near, p.distanceTo(mc.player));
				bridged |= Link.bridged(id);
				slow = Math.max(slow, Link.pressure(id));
			}
		}
		if (to.isEmpty()) {
			seers = to;
			return;
		}
		byte what = !Store.settings.showScreen ? OFF : PhoneUi.secret() || PhoneUi.MAIN.secret ? HIDDEN : PICTURE;
		long mark = what == PICTURE ? Mirror.stamp(250) : 0;
		// a picture can be lost on the way: the last one leaves again now and then
		if (what == kind && mark == stamp && to.equals(seers) && now - last < AGAIN) return;
		if (what != PICTURE) {
			for (UUID id : to) Link.screen(id, new byte[] {what});
			kept(what, mark, to, now);
			return;
		}
		int fps = near > CLOSE * 2 ? 6 : 12;
		if (bridged || slow > 0 || CallClient.active() || mc.getFps() < 45) fps = Math.min(fps, 5);
		int w = near > CLOSE * 2 ? 120 : near > CLOSE || bridged ? 160 : 200;
		boolean wide = PhoneUi.MAIN.shownWide();
		encoding = Mirror.read(wide ? w * 2 : w, wide ? w : w * 2, image -> WORKER.execute(() -> {
			byte[] data = null;
			try {
				data = Pictures.toJpeg(image, 0.5F);
				if (data.length > MAX) data = Pictures.toJpeg(image, 0.3F);
			} catch (IOException e) {
				dev.resurgence.phone.ResurgencePhone.LOG.warn("Cannot encode the screen", e);
			}
			byte[] ready = data;
			mc.execute(() -> {
				encoding = false;
				// in the meantime something private may have opened
				if (ready == null || ready.length > MAX || kind != PICTURE || !Store.settings.showScreen || PhoneUi.secret()) return;
				for (UUID id : to) Link.screen(id, ready);
				sent++;
				bytes += (long) ready.length * to.size();
			});
		}));
		if (!encoding) return;
		kept(what, mark, to, now);
		due = now + 1_000_000_000L / fps;
	}

	private static void kept(byte what, long mark, List<UUID> to, long now) {
		kind = what;
		stamp = mark;
		seers = to;
		last = now;
	}

	// ---- theirs ----

	private static final class Theirs {
		final Moving picture;
		byte kind;
		long heard;

		Theirs(UUID player) {
			picture = new Moving("screen_" + player);
		}
	}

	/** By Minecraft account. */
	private static final Map<UUID, Theirs> THEIRS = new HashMap<>();
	private static final AtomicInteger decoding = new AtomicInteger();

	/** From the network thread. */
	static void receive(UUID friend, byte[] data) {
		if (data.length == 1) {
			Minecraft.getInstance().execute(() -> put(friend, data[0] == HIDDEN ? HIDDEN : OFF, null));
			return;
		}
		if (data.length > MAX || decoding.get() > 4) return;
		decoding.incrementAndGet();
		WORKER.execute(() -> {
			try {
				BufferedImage img = Pictures.fromJpeg(data, 512);
				Minecraft.getInstance().execute(() -> put(friend, PICTURE, img));
			} catch (IOException e) {
				dev.resurgence.phone.ResurgencePhone.LOG.debug("Bad screen", e);
			} finally {
				decoding.decrementAndGet();
			}
		});
	}

	private static void put(UUID friend, byte kind, BufferedImage img) {
		Store.Contact c = Store.book.contacts.get(friend.toString());
		if (c == null || c.game == null || PhoneView.using(c.game) == 0) return;
		Theirs t = THEIRS.computeIfAbsent(c.game, Theirs::new);
		t.kind = kind;
		t.heard = System.currentTimeMillis();
		if (img == null) return;
		t.picture.show(img);
		shown++;
	}

	/** The phone went away: the next time it begins black. */
	static void forget(UUID player) {
		Theirs t = THEIRS.get(player);
		if (t != null) t.kind = OFF;
	}

	/** What is on the phone of this player; the picture lies on its side when it is wider than tall. */
	record Glass(Identifier texture, boolean lie) {}

	/** Null when the screen is black. */
	static Glass of(UUID player) {
		Theirs t = THEIRS.get(player);
		if (t == null || t.kind == OFF || System.currentTimeMillis() - t.heard > SILENCE) return null;
		return t.kind == HIDDEN ? new Glass(cover(), false) : t.picture.w == 0 ? null : new Glass(t.picture.id, t.picture.w > t.picture.h);
	}

	private static Moving cover;

	/** A padlock, drawn here: of what is private nothing leaves the other phone. */
	private static Identifier cover() {
		if (cover != null) return cover.id;
		BufferedImage img = new BufferedImage(180, 360, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setPaint(new GradientPaint(0, 0, new Color(0x2B3350), 0, 360, new Color(0x12141C)));
		g.fillRect(0, 0, 180, 360);
		g.setColor(new Color(0xE8EAF2));
		g.setStroke(new BasicStroke(9));
		g.drawArc(68, 132, 44, 56, 0, 180);
		g.fillRoundRect(56, 164, 68, 54, 14, 14);
		g.setColor(new Color(0x1E2336));
		g.fillOval(83, 180, 14, 14);
		g.fillRect(87, 188, 6, 16);
		g.dispose();
		cover = new Moving("screen_private");
		cover.show(img);
		return cover.id;
	}
}
