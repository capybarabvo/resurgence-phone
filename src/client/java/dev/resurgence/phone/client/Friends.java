package dev.resurgence.phone.client;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import dev.resurgence.phone.ResurgencePhone;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.util.Util;
import net.minecraft.world.entity.player.PlayerSkin;

/** What two phones say to each other over the direct link, and who the friends are. */
final class Friends implements Link.Listener {
	static final int MAX_TEXT = 256, MAX_PHOTO = 380_000;
	private static final int PROFILE = 1, MESSAGE = 2, RECEIPT = 3, CALL = 4, USING = 5, GAME = 6, SCORES = 7;
	private static final Gson GSON = new Gson();

	/** The readable part of every packet; each kind uses the fields it needs. */
	static final class Head {
		String id, text, name, game, call;
		long time;
		boolean flag;
	}

	static void start() {
		if (!Store.book.contacts.isEmpty()) open();
	}

	static void open() {
		if (Link.started()) return;
		Link.start(new Friends());
		Store.book.contacts.values().forEach(c -> Link.add(Vault.unb64(c.key), c.places, false));
	}

	/** Adds the friend whose code is in the clipboard. */
	static void paste(String text) {
		Link.Code code = Link.read(text);
		if (code == null) {
			PhoneUi.toast(PhoneUi.tr("bad_code"));
			return;
		}
		Store.Contact c = Store.book.contacts.computeIfAbsent(Vault.idOf(code.key()).toString(), k -> new Store.Contact());
		c.name = code.name();
		c.key = Vault.b64(code.key());
		c.places = new ArrayList<>(code.places());
		Store.saveBook();
		Link.add(code.key(), code.places(), true);
		PhoneUi.toast(PhoneUi.tr("friend_added", c.name));
	}

	static void remove(UUID id) {
		if (id.equals(CallClient.peer)) CallClient.hangup();
		Link.remove(id);
		Store.Contact c = Store.book.contacts.remove(id.toString());
		Games.forget(id);
		if (c != null && c.game != null) PhoneView.USING.remove(c.game);
		Store.saveBook();
	}

	// ---- sending ----

	private static byte[] pack(int kind, Head h, byte[] extra) {
		byte[] json = GSON.toJson(h).getBytes(StandardCharsets.UTF_8);
		return ByteBuffer.allocate(3 + json.length + extra.length).put((byte) kind).putShort((short) json.length).put(json).put(extra).array();
	}

	static boolean call(UUID to, String call, String event, boolean flag) {
		Head h = new Head();
		h.call = call;
		h.text = event;
		h.flag = flag;
		return Link.send(to, pack(CALL, h, new byte[0]));
	}

	/** One line of a match; returns false while the friend is not connected. */
	static boolean match(UUID to, Head h, List<Integer> moves) {
		ByteBuffer b = ByteBuffer.allocate(moves.size() * 2);
		for (int m : moves) b.putShort((short) m);
		return Link.send(to, pack(GAME, h, b.array()));
	}

	static void scores(UUID to, Map<String, Integer> best) {
		Link.send(to, pack(SCORES, new Head(), GSON.toJson(best).getBytes(StandardCharsets.UTF_8)));
	}

	static void using(boolean now) {
		Head h = new Head();
		h.flag = now;
		for (String id : Store.book.contacts.keySet()) Link.send(UUID.fromString(id), pack(USING, h, new byte[0]));
	}

	/** Sends one stored message; it stays "waiting" until the friend is connected. */
	static void deliver(UUID to, Store.Message m) {
		if (!Link.online(to)) {
			m.status = 1;
			return;
		}
		m.status = 3;
		Head h = new Head();
		h.id = m.id;
		h.text = m.text;
		h.time = m.time;
		if (m.photo.isEmpty()) {
			Link.send(to, pack(MESSAGE, h, new byte[0]));
			return;
		}
		Store.withPhoto(m.photo, image -> {
			try {
				var small = Pictures.fit(image, 480, 640);
				byte[] data = Pictures.toJpeg(small, 0.8F);
				if (data.length > MAX_PHOTO) data = Pictures.toJpeg(small, 0.3F);
				if (data.length > MAX_PHOTO || !Link.send(to, pack(MESSAGE, h, data))) m.status = data.length > MAX_PHOTO ? 2 : 1;
			} catch (IOException e) {
				ResurgencePhone.LOG.warn("Cannot prepare the photo", e);
				m.status = 2;
			}
			PhoneUi.dirty();
		}, () -> m.status = 2);
	}

	// ---- receiving (network thread) ----

	private static void game(Runnable r) {
		Minecraft.getInstance().execute(r);
	}

	@Override
	public void online(UUID friend, boolean online) {
		game(() -> {
			Store.Contact c = Store.book.contacts.get(friend.toString());
			if (c == null) return;
			if (online) {
				Head h = new Head();
				h.name = Minecraft.getInstance().getUser().getName();
				h.game = Minecraft.getInstance().getUser().getProfileId().toString();
				h.flag = PhoneView.usingNow();
				Link.send(friend, pack(PROFILE, h, new byte[0]));
				for (Store.Message m : c.messages) if (m.mine && (m.status == 1 || m.status == 3)) deliver(friend, m);
			} else if (c.game != null) {
				PhoneView.USING.remove(c.game);
			}
			CallClient.onLink(friend, online);
			if (online) Games.onLink(friend);
			PhoneUi.dirty();
		});
	}

	@Override
	public void places(UUID friend, List<String> addresses) {
		game(() -> {
			Store.Contact c = Store.book.contacts.get(friend.toString());
			if (c == null || c.places.equals(addresses)) return;
			c.places = addresses;
			Store.saveBook();
		});
	}

	@Override
	public void video(UUID friend, byte[] jpeg) {
		game(() -> {
			if (friend.equals(CallClient.peer)) CallClient.onFrame(jpeg);
		});
	}

	@Override
	public void audio(UUID friend, int seq, byte[] data) {
		if (CallClient.state == CallClient.State.CONNECTED && friend.equals(CallClient.peer)) Voice.receive(seq, data);
	}

	@Override
	public void message(UUID friend, byte[] data) {
		if (data.length < 3) return;
		int n = ByteBuffer.wrap(data, 1, 2).getShort() & 0xFFFF;
		if (n > data.length - 3) return;
		Head h;
		try {
			h = GSON.fromJson(new String(data, 3, n, StandardCharsets.UTF_8), Head.class);
		} catch (JsonParseException e) {
			return;
		}
		if (h == null) return;
		byte[] extra = Arrays.copyOfRange(data, 3 + n, data.length);
		game(() -> {
			Store.Contact c = Store.book.contacts.get(friend.toString());
			if (c != null) read(friend, c, data[0], h, extra);
		});
	}

	private static void read(UUID friend, Store.Contact c, int kind, Head h, byte[] extra) {
		switch (kind) {
			case PROFILE -> {
				c.name = name(h.name);
				try {
					c.game = UUID.fromString(h.game);
					if (h.flag) PhoneView.USING.add(c.game);
				} catch (RuntimeException e) {
					c.game = null;
				}
				Store.saveBook();
			}
			case MESSAGE -> {
				if (h.id == null || h.id.length() > 40) return;
				Head back = new Head();
				back.id = h.id;
				// the same message can come twice when the first receipt was lost
				if (c.messages.stream().noneMatch(m -> !m.mine && h.id.equals(m.id))) {
					Store.Message m = new Store.Message();
					m.id = h.id;
					m.text = clean(h.text, MAX_TEXT);
					m.time = Math.min(h.time, System.currentTimeMillis());
					PhoneUi.onMessage(friend, c, m, extra);
				}
				Link.send(friend, pack(RECEIPT, back, new byte[0]));
			}
			case RECEIPT -> {
				for (Store.Message m : c.messages) if (m.mine && m.id.equals(h.id)) m.status = 0;
				Store.saveBook();
			}
			case CALL -> {
				if (h.call != null && h.text != null) CallClient.onEvent(friend, c.name, h.call, h.text, h.flag);
			}
			case USING -> {
				if (c.game == null) return;
				if (h.flag) PhoneView.USING.add(c.game);
				else PhoneView.USING.remove(c.game);
			}
			case GAME -> {
				List<Integer> moves = new ArrayList<>();
				ByteBuffer b = ByteBuffer.wrap(extra);
				while (b.remaining() > 1 && moves.size() < Games.MAX_MOVES) moves.add(b.getShort() & 0xFFFF);
				Games.onEvent(friend, c, h, moves);
			}
			case SCORES -> {
				try {
					Map<?, ?> best = GSON.fromJson(new String(extra, StandardCharsets.UTF_8), Map.class);
					if (best != null) Games.onScores(friend, c, best);
				} catch (JsonParseException e) {
					return;
				}
			}
			default -> { }
		}
		PhoneUi.dirty();
	}

	static String name(String s) {
		String n = s == null ? "" : s.replaceAll("[^A-Za-z0-9_]", "");
		return n.isEmpty() ? "?" : n.substring(0, Math.min(16, n.length()));
	}

	/** Text from others: no control characters, no colour codes, not too long. */
	static String clean(String s, int max) {
		if (s == null) return "";
		String t = s.replaceAll("[\\p{Cntrl}\u00a7]", "");
		return t.length() > max ? t.substring(0, max) : t;
	}

	// ---- faces ----

	private static final Map<UUID, Supplier<PlayerSkin>> SKINS = new ConcurrentHashMap<>();

	/** Skin of a player who may be on another server; the game's own skin service is asked once. */
	static PlayerSkin skin(UUID player) {
		Minecraft mc = Minecraft.getInstance();
		PlayerInfo info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(player);
		if (info != null) return info.getSkin();
		return SKINS.computeIfAbsent(player, id -> {
			PlayerSkin plain = DefaultPlayerSkin.get(id);
			if (id.version() != 4) return () -> plain; // offline accounts have no skin to ask for
			CompletableFuture.supplyAsync(() -> mc.services().profileResolver().fetchById(id), Util.nonCriticalIoPool())
					.thenAcceptAsync(p -> p.ifPresent(profile -> {
						SKINS.put(id, mc.getSkinManager().createLookup(profile, false));
						PhoneUi.dirty();
					}), mc);
			return () -> plain;
		}).get();
	}
}
