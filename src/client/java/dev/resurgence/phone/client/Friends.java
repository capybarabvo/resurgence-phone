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

/** What two phones say to each other, and who the friends are. */
final class Friends implements Link.Listener {
	static final int MAX_TEXT = 256, MAX_PHOTO = 380_000;
	private static final int PROFILE = 1, MESSAGE = 2, RECEIPT = 3, CALL = 4, USING = 5, GAME = 6, SCORES = 7, GROUP = 8, GROUP_TEXT = 9, GROUP_RECEIPT = 10, GROUP_LEAVE = 11, GROUP_CALL = 12;
	/** What this phone can do, told to the friends. */
	private static final int PHONE = 3;
	/** Without this player. */
	static final int MAX_MEMBERS = 9;
	private static final int MAX_GROUPS = 40, MAX_ASKED = 30;
	private static final Gson GSON = new Gson();

	/** The readable part of every packet; each kind uses the fields it needs. */
	static final class Head {
		String id, text, name, game, call, group, model;
		/** Colours of the phone. */
		int back, frame;
		int phone;
		long time;
		boolean flag;
		/** Of a match: version of the rules, minutes and seconds for each move, time still left to the sender. */
		int rules, minutes, add, left;
	}

	private static void dress(Head h) {
		h.model = Store.settings.model;
		h.back = Store.settings.back;
		h.frame = Store.settings.frame;
	}

	/** After the code of the phone: from here on the friends can reach us. */
	static void open() {
		if (Link.started()) return;
		// data brought from another modpack can have this very phone among its friends
		Store.book.contacts.remove(myId());
		Store.book.asked.remove(myId());
		Link.start(new Friends());
		Store.book.contacts.values().forEach(c -> Link.add(Vault.unb64(c.key), c.places, false, true));
		Store.book.groups.values().forEach(Friends::meet);
		Bridge.start();
	}

	/** Lets the members of a group who are not friends reach us through the bridge. */
	private static void meet(Store.Group g) {
		if (!g.over) g.members.forEach((id, m) -> {
			if (!Store.book.contacts.containsKey(id)) Link.add(Vault.unb64(m.key), List.of(), false, false);
		});
	}

	/** Closes the link with who is no longer a friend nor in a group with us. */
	private static void part(UUID id, String key) {
		if (!Store.known(id)) Link.remove(id);
		else if (Store.contact(id) == null) Link.add(Vault.unb64(key), List.of(), false, false);
	}

	private static String me() {
		return Minecraft.getInstance().getUser().getName();
	}

	// ---- becoming friends, over the bridge ----

	private static boolean signal(String key, String kind, boolean reply, List<String> places, boolean keep) {
		Bridge.Signal s = new Bridge.Signal();
		s.kind = kind;
		s.name = me();
		s.game = Minecraft.getInstance().getUser().getProfileId();
		s.reply = reply;
		s.places = places;
		return Bridge.signal(Vault.unb64(key), s, keep);
	}

	/** The new friend, and on our side the addresses: they are given only here, after both said yes. */
	private static void befriend(String key, String name, UUID game, List<String> places) {
		String id = Vault.idOf(Vault.unb64(key)).toString();
		boolean fresh = !Store.book.contacts.containsKey(id);
		Store.Contact c = Store.book.contacts.computeIfAbsent(id, k -> new Store.Contact());
		c.name = name;
		c.key = key;
		if (game != null) c.game = game;
		if (!places.isEmpty()) c.places = new ArrayList<>(places);
		Store.book.asked.remove(id);
		Store.book.asking.remove(id);
		PhoneUi.forget("ask:" + id);
		Store.saveBook();
		Link.add(Vault.unb64(key), places, true, true);
		if (fresh) PhoneUi.toast(PhoneUi.tr("friend_added", name));
		tellPlaces(key, false);
		PhoneUi.dirty();
	}

	private static void tellPlaces(String key, boolean reply) {
		Link.prepareCode();
		signal(key, "places", reply, Link.places(), false);
	}

	/** Yes to a request. */
	static void accept(String id) {
		Store.Member m = Store.book.asking.get(id);
		if (m == null) return;
		if (!signal(m.key, "yes", false, null, true)) {
			PhoneUi.toast(PhoneUi.tr("bridge.off"));
			return;
		}
		befriend(m.key, m.name, m.game, List.of());
	}

	static void refuse(String id) {
		PhoneUi.forget("ask:" + id);
		Store.book.asking.remove(id);
		Store.book.asked.remove(id);
		Store.saveBook();
	}

	static void onBridge(boolean on) {
		game(() -> {
			PhoneUi.dirty();
			if (!on) return;
			Link.prepareCode();
			placesAt = System.currentTimeMillis() + 2_500; // the address seen from outside comes meanwhile
			Store.book.asked.values().forEach(m -> signal(m.key, "ask", false, null, true));
		});
	}

	private static long placesAt = Long.MAX_VALUE;

	static void tick() {
		long now = System.currentTimeMillis();
		if (now < placesAt || !Bridge.ready()) return;
		placesAt = now + 150_000;
		List<String> places = Link.places();
		Store.book.contacts.forEach((id, c) -> {
			if (!Link.online(UUID.fromString(id))) signal(c.key, "places", false, places, false);
		});
	}

	/** From the network. The bridge cannot write these: they are sealed with the key of the sender. */
	static void onSignal(byte[] from, Bridge.Signal s) {
		game(() -> {
			String key = Vault.b64(from), id = Vault.idOf(from).toString();
			boolean friend = Store.book.contacts.containsKey(id);
			switch (s.kind) {
				case "ask" -> {
					if (friend || Store.book.asked.containsKey(id)) {
						// they lost us, or both asked: nothing to decide
						signal(key, "yes", false, null, true);
						befriend(key, name(s.name), s.game, List.of());
						return;
					}
					if (Store.book.asking.containsKey(id) || Store.book.asking.size() >= MAX_ASKED) return;
					Store.Member m = new Store.Member();
					m.key = key;
					m.name = name(s.name);
					m.game = s.game;
					m.time = System.currentTimeMillis();
					Store.book.asking.put(id, m);
					Store.saveBook();
					// the name in a request is only what they say: the bridge knows whose it is
					Account.find(m.name, found -> {
						if (found == null || found.stream().noneMatch(p -> p.name().equalsIgnoreCase(m.name) && !p.link().equals(java.util.HexFormat.of().formatHex(from)))) return;
						m.name += " (?)";
						Store.saveBook();
						PhoneUi.toast(PhoneUi.tr("ask.fake", m.name));
					});
					PhoneUi.note(new PhoneUi.Note("plus", 0xFF2BA7A0, m.name, PhoneUi.tr("ask.note"), PhoneUi.App.ADD, null, "ask:" + id));
					CallClient.play(net.minecraft.sounds.SoundEvents.SCULK_CLICKING, 1.3F);
				}
				case "yes" -> {
					if (Store.book.asked.containsKey(id)) befriend(key, name(s.name), s.game, List.of());
				}
				case "places" -> {
					if (!friend) return;
					List<String> places = s.places == null ? List.of() : s.places.stream().limit(6).toList();
					Link.prepareCode();
					Link.add(from, places, true, true);
					if (!s.reply) tellPlaces(key, true);
				}
				default -> { }
			}
		});
	}

	/** Adds the friend whose code is in the clipboard. */
	static void paste(String text) {
		Link.Code code = Link.read(text);
		if (code == null) {
			PhoneUi.toast(PhoneUi.tr("bad_code"));
			return;
		}
		open();
		String id = Vault.idOf(code.key()).toString(), key = Vault.b64(code.key());
		if (!code.places().isEmpty()) { // a code of the old kind: both must paste it
			befriend(key, code.name(), null, code.places());
			return;
		}
		if (Store.book.contacts.containsKey(id)) {
			PhoneUi.toast(PhoneUi.tr("friend_already", code.name()));
			return;
		}
		if (Store.book.asking.containsKey(id)) {
			accept(id);
			return;
		}
		Store.Member m = new Store.Member();
		m.key = key;
		m.name = code.name();
		ask(id, m);
	}

	/** Asks somebody to become a friend; without the bridge it leaves as soon as that is back. */
	static void ask(String id, Store.Member who) {
		if (id.equals(myId())) return;
		if (Store.book.asking.containsKey(id)) {
			accept(id);
			return;
		}
		Store.Member m = new Store.Member();
		m.key = who.key;
		m.name = who.name;
		m.game = who.game;
		m.time = System.currentTimeMillis();
		Store.book.asked.put(id, m);
		Store.saveBook();
		PhoneUi.toast(PhoneUi.tr(signal(m.key, "ask", false, null, true) ? "ask.sent" : "ask.later", m.name));
	}

	static void remove(UUID id) {
		if (id.equals(CallClient.peer)) CallClient.hangup();
		Store.Contact c = Store.book.contacts.remove(id.toString());
		if (c != null) part(id, c.key);
		Games.forget(id);
		if (c != null && c.game != null) PhoneView.using(c.game, 0, new PhoneView.Look("", 0, 0));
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

	static void using(int now) {
		Head h = new Head();
		h.flag = now > 0;
		h.time = now;
		dress(h);
		for (String id : Store.book.contacts.keySet()) Link.send(UUID.fromString(id), pack(USING, h, new byte[0]));
	}

	// ---- groups ----

	static String myId() {
		return Vault.idOf(Vault.linkPublic).toString();
	}

	static boolean owns(Store.Group g) {
		return g.owner.equals(myId());
	}

	/** Makes a group, or adds friends to one of ours. */
	static Store.Group gather(Store.Group g, String name, java.util.Collection<UUID> friends) {
		if (g == null) {
			g = new Store.Group();
			g.id = UUID.randomUUID().toString();
			g.owner = myId();
			g.name = clean(name, 24);
			Store.book.groups.put(g.id, g);
		}
		for (UUID id : friends) {
			Store.Contact c = Store.contact(id);
			if (c == null || g.members.size() >= MAX_MEMBERS) continue;
			Store.Member m = new Store.Member();
			m.key = c.key;
			m.name = c.name;
			m.game = c.game;
			g.members.put(id.toString(), m);
		}
		changed(g, g.members.keySet());
		return g;
	}

	static void takeOut(Store.Group g, String member) {
		List<String> all = List.copyOf(g.members.keySet());
		Store.Member gone = g.members.remove(member);
		changed(g, all);
		if (gone != null) part(UUID.fromString(member), gone.key);
	}

	private static void changed(Store.Group g, java.util.Collection<String> to) {
		g.version = Math.max(g.version + 1, System.currentTimeMillis());
		Store.saveBook();
		to.forEach(id -> roster(g, UUID.fromString(id)));
	}

	/** Who is in the group, told by its owner. */
	private static void roster(Store.Group g, UUID to) {
		Head h = new Head();
		h.group = g.id;
		h.name = g.name;
		h.time = g.version;
		Map<String, Store.Member> all = new java.util.LinkedHashMap<>(g.members);
		Store.Member mine = new Store.Member();
		mine.key = Vault.b64(Vault.linkPublic);
		mine.name = me();
		mine.game = Minecraft.getInstance().getUser().getProfileId();
		all.put(g.owner, mine);
		Link.send(to, pack(GROUP, h, GSON.toJson(all.values()).getBytes(StandardCharsets.UTF_8)));
	}

	private static void onRoster(UUID from, Head h, byte[] extra) {
		if (h.group == null || h.group.length() > 40) return;
		Store.Group g = Store.book.groups.get(h.group);
		// only friends can add us, and only the owner can change a group
		if (g == null ? Store.contact(from) == null || Store.book.groups.size() >= MAX_GROUPS : !g.owner.equals(from.toString()) || h.time <= g.version && !g.over) return;
		Store.Member[] all = GSON.fromJson(new String(extra, StandardCharsets.UTF_8), Store.Member[].class);
		if (all == null || all.length > MAX_MEMBERS + 1) return;
		Map<String, Store.Member> members = new java.util.LinkedHashMap<>();
		boolean in = false;
		for (Store.Member m : all) {
			byte[] key = m == null || m.key == null ? new byte[0] : Vault.unb64(m.key);
			if (key.length != 32) return;
			if (Arrays.equals(key, Vault.linkPublic)) {
				in = true;
				continue;
			}
			m.name = name(m.name);
			m.key = Vault.b64(key);
			members.put(Vault.idOf(key).toString(), m);
		}
		if (g == null) {
			if (!in) return;
			g = new Store.Group();
			g.id = h.group;
			g.owner = from.toString();
			Store.book.groups.put(g.id, g);
			PhoneUi.note(new PhoneUi.Note("people", 0xFF8E6BE8, clean(h.name, 24), PhoneUi.tr("group.added", Store.nameOf(from)), PhoneUi.App.CHAT, null, "group:" + g.id));
		}
		Map<String, Store.Member> before = g.members;
		g.name = clean(h.name, 24);
		g.version = h.time;
		g.over = !in;
		g.members = members;
		tidy(g);
		Store.saveBook();
		meet(g);
		before.forEach((id, m) -> {
			if (g(h.group, id)) part(UUID.fromString(id), m.key);
		});
		if (!in) CallClient.onGroupOver(g.id);
	}

	private static boolean g(String group, String id) {
		Store.Group g = Store.book.groups.get(group);
		return g.over || !g.members.containsKey(id);
	}

	/** Messages no longer wait for who has left. */
	private static void tidy(Store.Group g) {
		for (Store.Message m : g.messages) {
			if (m.missing != null && m.missing.removeIf(id -> !g.members.containsKey(id)) && m.missing.isEmpty()) m.status = 0;
		}
	}

	/** Leaves a group; when it is ours it closes for everybody. */
	static void leave(Store.Group g) {
		CallClient.onGroupOver(g.id);
		Head h = new Head();
		h.group = g.id;
		if (!g.over) for (String id : g.members.keySet()) Link.send(UUID.fromString(id), pack(GROUP_LEAVE, h, new byte[0]));
		Store.book.groups.remove(g.id);
		g.members.forEach((id, m) -> part(UUID.fromString(id), m.key));
		Store.saveBook();
	}

	private static void onLeave(UUID from, Store.Group g) {
		Store.Member gone = g.members.get(from.toString());
		if (g.owner.equals(from.toString())) {
			g.over = true;
			CallClient.onGroupOver(g.id);
			g.members.forEach((id, m) -> part(UUID.fromString(id), m.key));
		} else if (owns(g)) {
			takeOut(g, from.toString());
		} else {
			g.members.remove(from.toString());
			part(from, gone.key);
		}
		tidy(g);
		Store.saveBook();
	}

	static void groupCall(UUID to, String group, String call, String event, boolean flag) {
		Head h = new Head();
		h.group = group;
		h.call = call;
		h.text = event;
		h.flag = flag;
		Link.send(to, pack(GROUP_CALL, h, new byte[0]));
	}

	/** Sends a stored message to the members who do not have it and are connected now. */
	static void deliver(Store.Group g, Store.Message m, UUID only) {
		List<UUID> to = m.missing.stream().map(UUID::fromString).filter(id -> (only == null || id.equals(only)) && Link.online(id)).toList();
		m.status = m.missing.isEmpty() ? 0 : 1;
		if (to.isEmpty()) return;
		Head h = new Head();
		h.group = g.id;
		h.id = m.id;
		h.text = m.text;
		h.time = m.time;
		if (m.photo.isEmpty()) {
			for (UUID id : to) Link.send(id, pack(GROUP_TEXT, h, new byte[0]));
			return;
		}
		for (boolean moves : new boolean[] {true, false}) {
			List<UUID> some = to.stream().filter(id -> (Gif.is(m.photo) && moves(g, id)) == moves).toList();
			if (!some.isEmpty()) picture(m, moves, data -> some.forEach(id -> Link.send(id, pack(GROUP_TEXT, h, data))));
		}
	}

	/** Versions before 5.1 show only the first picture of a GIF. */
	private static boolean moves(Store.Group g, UUID id) {
		Store.Contact c = Store.contact(id);
		Store.Member member = g == null ? null : g.members.get(id.toString());
		return c != null && c.phone >= 3 || member != null && member.phone >= 3;
	}

	/** The picture of a message as it travels, whole if it is a GIF that moves. */
	private static void picture(Store.Message m, boolean moves, java.util.function.Consumer<byte[]> then) {
		Runnable missing = () -> {
			m.status = 2;
			PhoneUi.dirty();
		};
		java.util.function.Consumer<byte[]> ready = data -> {
			if (data.length > MAX_PHOTO) m.status = 2;
			else then.accept(data);
			PhoneUi.dirty();
		};
		if (moves) Gif.bytes(m.photo, ready, missing);
		else Store.withPhoto(m.photo, image -> {
			try {
				ready.accept(small(image));
			} catch (IOException e) {
				ResurgencePhone.LOG.warn("Cannot prepare the photo", e);
				missing.run();
			}
		}, missing);
	}

	private static byte[] small(java.awt.image.BufferedImage image) throws IOException {
		var small = Pictures.fit(image, 480, 640);
		byte[] data = Pictures.toJpeg(small, 0.8F);
		return data.length > MAX_PHOTO ? Pictures.toJpeg(small, 0.3F) : data;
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
		picture(m, Gif.is(m.photo) && moves(null, to), data -> {
			if (!Link.send(to, pack(MESSAGE, h, data))) m.status = 1;
		});
	}

	// ---- receiving (network thread) ----

	private static void game(Runnable r) {
		Minecraft.getInstance().execute(r);
	}

	@Override
	public void online(UUID friend, boolean online) {
		game(() -> {
			Store.Contact c = Store.book.contacts.get(friend.toString());
			if (!Store.known(friend)) return;
			if (online) {
				Head h = new Head();
				h.name = Minecraft.getInstance().getUser().getName();
				h.game = Minecraft.getInstance().getUser().getProfileId().toString();
				h.time = c == null ? 0 : PhoneView.usingNow();
				h.flag = h.time > 0;
				dress(h);
				h.phone = PHONE;
				Link.send(friend, pack(PROFILE, h, new byte[0]));
				if (c != null) for (Store.Message m : c.messages) if (m.mine && (m.status == 1 || m.status == 3)) deliver(friend, m);
				for (Store.Group g : Store.book.groups.values()) {
					if (g.over || !g.members.containsKey(friend.toString())) continue;
					if (owns(g)) roster(g, friend);
					for (Store.Message m : g.messages) if (m.missing != null && m.missing.contains(friend.toString()) && m.status != 2) deliver(g, m, friend);
				}
			} else if (c != null && c.game != null) {
				PhoneView.using(c.game, 0, new PhoneView.Look("", 0, 0));
			}
			CallClient.onLink(friend, online);
			if (online && c != null) Games.onLink(friend);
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
			CallClient.onFrame(friend, jpeg);
		});
	}

	@Override
	public void screen(UUID friend, byte[] data) {
		Screens.receive(friend, data);
	}

	@Override
	public void audio(UUID friend, int seq, byte[] data) {
		if (CallClient.talking.contains(friend)) Voice.receive(friend, seq, data);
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
			if (data[0] >= GROUP) readGroup(friend, data[0], h, extra);
			else if (c != null) read(friend, c, data[0], h, extra);
			else if (data[0] == PROFILE) stranger(friend, h);
		});
	}

	/** Somebody of a group who is not a friend: only the face is worth keeping. */
	private static void stranger(UUID who, Head h) {
		try {
			UUID game = UUID.fromString(h.game);
			for (Store.Group g : Store.book.groups.values()) if (g.members.containsKey(who.toString())) {
				g.members.get(who.toString()).game = game;
				g.members.get(who.toString()).phone = h.phone;
			}
		} catch (RuntimeException e) {
			return;
		}
		PhoneUi.dirty();
	}

	private static void readGroup(UUID from, int kind, Head h, byte[] extra) {
		if (kind == GROUP) {
			try {
				onRoster(from, h, extra);
			} catch (RuntimeException e) {
				ResurgencePhone.LOG.debug("Broken group", e);
			}
			PhoneUi.dirty();
			return;
		}
		Store.Group g = h.group == null ? null : Store.book.groups.get(h.group);
		if (g == null || g.over || !g.members.containsKey(from.toString())) return;
		switch (kind) {
			case GROUP_TEXT -> {
				if (h.id == null || h.id.length() > 40) return;
				if (g.messages.stream().noneMatch(m -> !m.mine && h.id.equals(m.id) && from.toString().equals(m.from))) {
					Store.Message m = new Store.Message();
					m.id = h.id;
					m.from = from.toString();
					m.text = clean(h.text, MAX_TEXT);
					m.time = Math.min(h.time, System.currentTimeMillis());
					PhoneUi.onGroupMessage(g, m, extra);
				}
				Head back = new Head();
				back.id = h.id;
				back.group = g.id;
				Link.send(from, pack(GROUP_RECEIPT, back, new byte[0]));
			}
			case GROUP_RECEIPT -> {
				for (Store.Message m : g.messages) {
					if (m.mine && m.id.equals(h.id) && m.missing != null && m.missing.remove(from.toString()) && m.missing.isEmpty()) m.status = 0;
				}
				Store.saveBook();
			}
			case GROUP_LEAVE -> onLeave(from, g);
			case GROUP_CALL -> {
				if (h.call != null && h.text != null && h.call.length() < 50) CallClient.onGroupEvent(from, g, h.call, h.text, h.flag);
			}
			default -> { }
		}
		PhoneUi.dirty();
	}

	private static void read(UUID friend, Store.Contact c, int kind, Head h, byte[] extra) {
		switch (kind) {
			case PROFILE -> {
				c.name = name(h.name);
				c.phone = h.phone;
				try {
					c.game = UUID.fromString(h.game);
					PhoneView.using(c.game, !h.flag ? 0 : h.time == 1 ? 1 : 2, new PhoneView.Look(h.model == null ? "" : h.model, h.back & 0xFFFFFF, h.frame & 0xFFFFFF));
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
				PhoneView.using(c.game, !h.flag ? 0 : h.time == 1 ? 1 : 2, new PhoneView.Look(h.model == null ? "" : h.model, h.back & 0xFFFFFF, h.frame & 0xFFFFFF));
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
