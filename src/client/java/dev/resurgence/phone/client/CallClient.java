package dev.resurgence.phone.client;

import dev.resurgence.phone.ResurgencePhone;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/**
 * The call seen from this player: state, outgoing video, incoming video. Main thread only.
 * In the call of a group every phone talks to every other one; nobody is in the middle.
 */
public final class CallClient {
	private CallClient() {}

	public enum State { NONE, RINGING, INCOMING, CONNECTED }

	/** Somebody who is in the call with us. */
	static final class Party {
		final UUID id;
		final int slot;
		boolean camera, muted;
		/** Whom this one does not want to hear. */
		final Set<UUID> deaf = new LinkedHashSet<>();

		Party(UUID id, int slot) {
			this.id = id;
			this.slot = slot;
		}

		Moving film() {
			return FILMS[slot];
		}
	}

	/** A call that goes on in a group, also when we are not in it. */
	private static final class Ongoing {
		final String call;
		final Set<UUID> in = new LinkedHashSet<>();

		Ongoing(String call) {
			this.call = call;
		}
	}

	/** Without this player. */
	static final int MAX_PARTIES = 5;
	private static final Moving[] FILMS = new Moving[MAX_PARTIES];

	static {
		for (int i = 0; i < MAX_PARTIES; i++) FILMS[i] = new Moving("peer" + i);
	}

	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Resurgence Phone video");
		t.setDaemon(true);
		return t;
	});

	static State state = State.NONE;
	/** The friend of a normal call; null in the call of a group. */
	static UUID peer;
	/** The group of the call, or null. */
	static String group;
	static String name = "";
	static boolean video, outgoing, muted, speaker, camera;
	/** The others see the screen of the phone instead of the camera. */
	static boolean sharing;
	static final Map<UUID, Party> parties = new LinkedHashMap<>();
	/** Whose voice we let in; also read by the network thread. */
	static final Set<UUID> talking = ConcurrentHashMap.newKeySet();
	/** Whom we do not want to hear in this call; also read by the thread of the speaker. */
	static final Set<UUID> silenced = ConcurrentHashMap.newKeySet();
	private static final Map<String, Ongoing> ONGOING = new HashMap<>();
	static long started;
	static int framesSent, framesShown;
	static long bytesSent;
	private static boolean cameraSent;
	private static long lastFrame, seenPass, aloneSince;
	private static final AtomicInteger encoding = new AtomicInteger(), decoding = new AtomicInteger();
	private static int ringTicks;
	private static boolean refused;
	private static final int MAX_FRAME = 30_000, MAX_SCREEN = 60_000;
	private static String call = "", lost;
	private static UUID lostPeer;
	private static long began;

	static boolean active() {
		return state != State.NONE;
	}

	/** How long ago the call began, in milliseconds. */
	static long ringing() {
		return System.currentTimeMillis() - began;
	}

	static int seconds() {
		return state == State.CONNECTED ? (int) ((System.currentTimeMillis() - started) / 1000) : 0;
	}

	static String clock() {
		return Video.clock(seconds());
	}

	/** The other one of a normal call, once connected. */
	static Party other() {
		return peer == null ? null : parties.get(peer);
	}

	/** The worst connection of the call, 0 to 3. */
	static int pressure() {
		return group == null ? Link.pressure(peer) : parties.keySet().stream().mapToInt(Link::pressure).max().orElse(0);
	}

	/** Who is in the call of this group now; empty when there is none. */
	static Set<UUID> ongoing(String groupId) {
		Ongoing o = ONGOING.get(groupId);
		return o == null ? Set.of() : o.in;
	}

	private static void act(String event, boolean flag) {
		if (group == null) Friends.call(peer, call, event, flag);
		else for (UUID id : List.copyOf(parties.keySet())) Friends.groupCall(id, group, call, event, flag);
	}

	/** Everybody in the group must know where a call goes on, not only who is in it. */
	private static void tell(String event, boolean flag) {
		Store.Group g = Store.book.groups.get(group);
		if (g != null) for (String id : g.members.keySet()) Friends.groupCall(UUID.fromString(id), group, call, event, flag);
	}

	static UUID me() {
		return UUID.fromString(Friends.myId());
	}

	/** Only here the voice goes away; the others are told, so that everybody sees who hears whom. */
	static void silence(UUID who) {
		boolean on = !silenced.remove(who) && silenced.add(who);
		act(SILENCE + who, on);
		PhoneUi.toast(PhoneUi.tr(on ? "silence.on" : "silence.off", Store.nameOf(who)));
	}

	private static final String SILENCE = "silence:";

	/** The names of those who do not hear this one, without us. */
	static List<String> deafTo(UUID who) {
		return parties.values().stream().filter(p -> p.deaf.contains(who)).map(p -> Store.nameOf(p.id)).toList();
	}

	private static void begin(State next, UUID who, Store.Group g, String id, boolean withVideo) {
		if (Video.camera()) Video.stop();
		sharing = false;
		state = next;
		outgoing = next != State.INCOMING;
		peer = who;
		group = g == null ? null : g.id;
		call = id;
		name = g == null ? Store.nameOf(who) : g.name;
		video = camera = cameraSent = withVideo;
		muted = speaker = refused = false;
		parties.clear();
		talking.clear();
		silenced.clear();
		for (Moving m : FILMS) m.hide();
		ringTicks = 0;
		began = aloneSince = System.currentTimeMillis();
		Lens.front = true;
		PhoneView.stowed = false;
		PhoneUi.showCall();
	}

	static void dial(UUID id, boolean withVideo) {
		if (active()) return;
		if (!Link.online(id)) {
			PhoneUi.toast(PhoneUi.tr("call.unreachable"));
			return;
		}
		begin(State.RINGING, id, null, UUID.randomUUID().toString(), withVideo);
		act("dial", withVideo);
	}

	/** Calls the group, or enters the call that goes on there. */
	static void dial(Store.Group g, boolean withVideo) {
		if (active() || g.over) return;
		Link.hurry();
		Ongoing o = ONGOING.get(g.id);
		if (o != null) {
			if (o.in.size() >= MAX_PARTIES) {
				PhoneUi.toast(PhoneUi.tr("call.full"));
				return;
			}
			begin(State.RINGING, null, g, o.call, withVideo);
			enter();
			return;
		}
		if (g.members.keySet().stream().noneMatch(id -> Link.online(UUID.fromString(id)))) {
			PhoneUi.toast(PhoneUi.tr("call.nobody"));
			return;
		}
		begin(State.RINGING, null, g, UUID.randomUUID().toString(), withVideo);
		tell("dial", withVideo);
	}

	/** We are in the call of the group from now; the others answer with "here". */
	private static void enter() {
		connected();
		cameraSent = camera;
		tell("join", camera);
	}

	static void accept() {
		if (state != State.INCOMING) return;
		if (group != null) {
			if (ongoing(group).size() >= MAX_PARTIES) {
				refused = true;
				end("full");
				return;
			}
			enter();
			return;
		}
		act("accept", camera);
		cameraSent = camera;
		connected();
		add(peer, video);
	}

	static void hangup() {
		if (!active()) return;
		refused = state == State.INCOMING;
		if (group == null) act(refused ? "decline" : "hangup", false);
		else if (!refused) tell("leave", false);
		end("ended");
	}

	static void toggleMute() {
		Voice.muted = muted = !muted;
		act("mute", muted);
	}

	static void toggleSpeaker() {
		speaker = !speaker;
		Voice.volume = speaker ? 2 : 1;
	}

	private static void connected() {
		state = State.CONNECTED;
		started = aloneSince = System.currentTimeMillis();
		Voice.muted = muted;
		Voice.volume = speaker ? 2 : 1;
		Voice.start();
		play(SoundEvents.AMETHYST_BLOCK_RESONATE, 1.4F);
		PhoneUi.showCall();
	}

	private static Party add(UUID id, boolean theirCamera) {
		Party p = parties.get(id);
		if (p == null) {
			if (parties.size() >= MAX_PARTIES) return null;
			int slot = 0;
			while (used(slot)) slot++;
			p = new Party(id, slot);
			p.film().hide();
			parties.put(id, p);
			talking.add(id);
		}
		p.camera = theirCamera;
		PhoneUi.dirty();
		return p;
	}

	private static boolean used(int slot) {
		return parties.values().stream().anyMatch(p -> p.slot == slot);
	}

	/** Closes the call on this side and writes it in the recents. */
	private static void end(String why) {
		Store.CallEntry e = new Store.CallEntry();
		e.id = peer == null ? "" : peer.toString();
		e.group = group;
		e.name = name;
		e.outgoing = outgoing;
		e.video = video;
		e.time = System.currentTimeMillis();
		e.seconds = seconds();
		e.missed = state == State.INCOMING && !refused;
		Store.addCall(e);
		Voice.stop();
		state = State.NONE;
		peer = null;
		group = null;
		parties.clear();
		talking.clear();
		camera = cameraSent = sharing = false;
		play(SoundEvents.AMETHYST_BLOCK_HIT, 0.6F);
		PhoneUi.toast(PhoneUi.tr("call." + why));
		PhoneUi.callEnded();
	}

	/** Something the friend's phone said about a call. */
	static void onEvent(UUID from, String who, String id, String event, boolean flag) {
		boolean mine = active() && from.equals(peer) && id.equals(call);
		if (event.equals("dial")) {
			if (mine) return;
			if (Minecraft.getInstance().player == null) {
				Friends.call(from, id, "away", false);
			} else if (state == State.RINGING && from.equals(peer)) {
				// both called at the same moment: the smaller id wins on both sides
				if (id.compareTo(call) < 0) {
					call = id;
					act("accept", camera);
					connected();
					add(from, flag);
				}
			} else if (active()) {
				Friends.call(from, id, "busy", false);
			} else {
				begin(State.INCOMING, from, null, id, flag);
			}
			return;
		}
		if (!mine) {
			// an answer to a call that is already over here
			if (event.equals("accept")) Friends.call(from, id, "hangup", false);
			return;
		}
		switch (event) {
			case "accept" -> {
				if (state != State.RINGING) return;
				connected();
				add(from, flag);
			}
			case "decline" -> end("declined");
			case "busy" -> end("busy");
			case "away" -> end("unreachable");
			case "hangup" -> end("ended");
			default -> set(from, event, flag);
		}
	}

	private static void set(UUID from, String event, boolean flag) {
		Party p = parties.get(from);
		if (p == null) return;
		if (event.equals("mute")) p.muted = flag;
		if (event.equals("camera")) {
			p.camera = flag;
			if (!flag) p.film().hide();
		}
		if (event.startsWith(SILENCE)) {
			for (UUID id : List.copyOf(parties.keySet())) if (event.endsWith(id.toString())) hears(p, id, flag);
			if (event.endsWith(Friends.myId())) hears(p, me(), flag);
		}
		PhoneUi.dirty();
	}

	private static void hears(Party p, UUID who, boolean not) {
		if (not) p.deaf.add(who);
		else p.deaf.remove(who);
	}

	/**
	 * The same for a group. "dial", "join", "here" and "on" all say that the sender is in the call: who started it, who
	 * has just entered, who answers to that, and who tells it to a phone that has just connected.
	 */
	static void onGroupEvent(UUID from, Store.Group g, String id, String event, boolean flag) {
		boolean here = active() && g.id.equals(group);
		Ongoing o = ONGOING.get(g.id);
		switch (event) {
			case "leave" -> {
				if (o != null && o.call.equals(id)) left(g.id, from);
				return;
			}
			case "mute", "camera" -> {
				if (here && id.equals(call)) set(from, event, flag);
				return;
			}
			case "dial", "join", "here", "on" -> { }
			default -> {
				if (event.startsWith(SILENCE) && here && id.equals(call)) set(from, event, flag);
				return;
			}
		}
		boolean dial = event.equals("dial");
		if (here && !id.equals(call)) {
			if (state == State.CONNECTED) {
				if (dial) Friends.groupCall(from, g.id, call, "on", camera);
				return;
			}
			// two calls started at the same moment: the one with people in it, or the smaller id on all sides
			if (dial && id.compareTo(call) > 0) return;
			call = id;
			o = null;
			if (state == State.RINGING) {
				ONGOING.put(g.id, o = new Ongoing(id));
				o.in.add(from);
				enter();
				add(from, flag);
				return;
			}
		}
		if (o == null || !o.call.equals(id)) ONGOING.put(g.id, o = new Ongoing(id));
		boolean fresh = o.in.isEmpty();
		o.in.add(from);
		if (here) {
			if (state == State.RINGING) connected();
			if (state == State.CONNECTED) {
				boolean known = parties.containsKey(from);
				if (add(from, flag) == null) return;
				if (event.equals("join") || event.equals("on") && !known) {
					Friends.groupCall(from, g.id, call, "here", cameraSent);
					if (muted) Friends.groupCall(from, g.id, call, "mute", true);
					for (UUID quiet : silenced) Friends.groupCall(from, g.id, call, SILENCE + quiet, true);
				}
			}
		} else if (dial && !active() && Minecraft.getInstance().player != null) {
			begin(State.INCOMING, null, g, id, flag);
		} else if (fresh) {
			PhoneUi.note(new PhoneUi.Note("call", PhoneUi.GREEN, g.name, PhoneUi.tr("group.calling"), PhoneUi.App.CHAT, null, "group:" + g.id));
		}
		PhoneUi.dirty();
	}

	/** Somebody is no longer in the call of a group. */
	private static void left(String groupId, UUID who) {
		Ongoing o = ONGOING.get(groupId);
		if (o == null || !o.in.remove(who)) return;
		if (o.in.isEmpty()) ONGOING.remove(groupId);
		PhoneUi.dirty();
		if (!active() || !groupId.equals(group)) return;
		boolean was = parties.remove(who) != null;
		talking.remove(who);
		if (state == State.INCOMING && o.in.isEmpty()) {
			end("ended");
		} else if (state == State.CONNECTED && was && parties.isEmpty()) {
			tell("leave", false);
			end("ended");
		}
	}

	/** The group was closed, or we are no longer in it. */
	static void onGroupOver(String groupId) {
		if (active() && groupId.equals(group)) hangup();
		ONGOING.remove(groupId);
	}

	/** The link with a friend opened or closed. */
	static void onLink(UUID friend, boolean online) {
		if (online && lost != null && friend.equals(lostPeer)) {
			Friends.call(friend, lost, "hangup", false);
			lost = null;
		}
		if (!online && active() && friend.equals(peer)) {
			lost = call;
			lostPeer = peer;
			end("lost");
		}
		if (!online) {
			for (String g : List.copyOf(ONGOING.keySet())) left(g, friend);
		} else if (group != null && state != State.INCOMING) {
			Store.Group g = Store.book.groups.get(group);
			if (g != null && g.members.containsKey(friend.toString())) Friends.groupCall(friend, group, call, state == State.RINGING ? "dial" : "on", cameraSent);
		}
	}

	static void play(SoundEvent sound, float pitch) {
		if (!Store.settings.silent) Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, 0.7F));
	}

	static void tick() {
		if (state == State.INCOMING && Store.settings.ringtone || state == State.RINGING) {
			int t = ringTicks++ % 40;
			if (t < 12 && t % 4 == 0) play(SoundEvents.AMETHYST_BLOCK_CHIME, state == State.RINGING ? 0.7F : t == 4 ? 1.6F : 1.2F);
		}
		if (!active()) return;
		long now = System.currentTimeMillis(), waiting = now - began;
		if (state == State.RINGING && waiting > 30_000) {
			if (group == null) act("hangup", false);
			else tell("leave", false);
			end("no_answer");
			return;
		}
		if (state == State.INCOMING && waiting > 35_000) {
			end("no_answer");
			return;
		}
		if (!parties.isEmpty()) aloneSince = now;
		if (state == State.CONNECTED && now - aloneSince > 15_000) {
			if (group != null) tell("leave", false);
			end("lost");
			return;
		}
		// the others must know when the camera stops, also when the phone goes back in the pocket
		boolean on = (camera || sharing) && PhoneView.visible();
		if (on != cameraSent && state != State.INCOMING) {
			cameraSent = on;
			act("camera", on);
		}
		if (state == State.CONNECTED && seconds() > 0) PhoneUi.dirtySlow();
	}

	/** Called every frame: sends one picture when a new one is ready and the previous one has left. */
	static void stream() {
		if (sharing) {
			share();
			return;
		}
		if (state != State.CONNECTED || !cameraSent || parties.isEmpty() || Lens.passCount == seenPass || encoding.get() > 0) return;
		int q = Store.settings.quality, many = parties.size();
		// 0 when the friend receives everything, up to 3; in a group who has a bad line only misses some pictures
		int slow = parties.keySet().stream().mapToInt(Link::pressure).min().orElse(0);
		long gap = 1_000_000_000L / new int[] {8, 15, 20}[q] * (2 + slow) / 2 * (3 + many) / 4;
		long now = System.nanoTime();
		if (now - lastFrame < gap) return;
		lastFrame = now;
		seenPass = Lens.passCount;
		// all the points of the camera where the line carries them; after a loss it stays smaller for a while, without going up and down
		if (slow > 0) smallUntil = now + 20_000_000_000L;
		boolean whole = q > 0 && many <= 2 && now >= smallUntil;
		float quality = new float[] {0.4F, 0.6F, 0.75F}[q] - slow * 0.1F - (many > 2 ? 0.1F : 0);
		int limit = whole ? MAX_SCREEN : many > 2 ? MAX_FRAME / 2 : MAX_FRAME;
		encoding.incrementAndGet();
		boolean asked = Lens.read(whole ? 1 : q == 0 || many > 3 ? 4 : 2, image -> {
			WORKER.execute(() -> {
				try {
					byte[] data = Pictures.toJpeg(image, Math.max(0.2F, quality));
					for (float less = quality - 0.15F; data.length > limit && less > 0.1F; less -= 0.15F) data = Pictures.toJpeg(image, less);
					byte[] ready = data;
					if (ready.length <= limit) {
						Minecraft.getInstance().execute(() -> send(ready, slow, false));
					}
				} catch (IOException e) {
					ResurgencePhone.LOG.warn("Cannot encode video", e);
				} finally {
					encoding.set(0);
				}
			});
		});
		if (!asked) encoding.set(0);
	}

	private static long smallUntil = System.nanoTime();

	private static void send(byte[] jpeg, int slow, boolean screen) {
		if (state != State.CONNECTED || !cameraSent || sharing != screen) return;
		for (UUID id : parties.keySet()) if (framesSent % (1 + Link.pressure(id) - Math.min(slow, Link.pressure(id))) == 0) Link.video(id, jpeg);
		framesSent++;
		bytesSent += jpeg.length;
	}

	/** The same for the screen: letters need sharper pictures, but most of the time nothing moves. */
	private static void share() {
		if (state != State.CONNECTED || !cameraSent || parties.isEmpty() || encoding.get() > 0) return;
		int many = parties.size(), slow = parties.keySet().stream().mapToInt(Link::pressure).min().orElse(0);
		long now = System.nanoTime(), passed = now - lastFrame, stamp = Mirror.stamp(40);
		// a picture can be lost on the way: the last one leaves again every second
		if (passed < 1_000_000_000L / new int[] {6, 8, 12}[Store.settings.quality] * (2 + slow) / 2 * (3 + many) / 4 || stamp == seenPass && passed < 1_000_000_000L) return;
		lastFrame = now;
		int w = many > 2 || slow > 1 ? 240 : 360, limit = many > 2 ? MAX_FRAME : MAX_SCREEN;
		encoding.incrementAndGet();
		boolean wide = PhoneUi.MAIN.shownWide();
		boolean asked = Mirror.read(wide ? w * 2 : w, wide ? w : w * 2, image -> WORKER.execute(() -> {
			try {
				byte[] data = Pictures.toJpeg(image, 0.7F);
				for (float q = 0.5F; data.length > limit && q > 0.1F; q -= 0.15F) data = Pictures.toJpeg(image, q);
				byte[] ready = data;
				if (ready.length <= limit) Minecraft.getInstance().execute(() -> send(ready, slow, true));
			} catch (IOException e) {
				ResurgencePhone.LOG.warn("Cannot encode the screen", e);
			} finally {
				encoding.set(0);
			}
		}));
		if (asked) seenPass = stamp;
		else encoding.set(0);
	}

	static void toggleShare() {
		if (state != State.CONNECTED) {
			PhoneUi.toast(PhoneUi.tr("share.call"));
			return;
		}
		sharing = !sharing;
		PhoneUi.toast(PhoneUi.tr(sharing ? "share.on" : "share.off"));
	}

	/** A readback can be lost when the picture size changes; do not wait forever. */
	static void unblock() {
		if (encoding.get() > 0 && System.nanoTime() - lastFrame > 1_000_000_000L) encoding.set(0);
	}

	static void onFrame(UUID from, byte[] jpeg) {
		if (state != State.CONNECTED || !parties.containsKey(from) || decoding.get() > 1 + parties.size()) return;
		decoding.incrementAndGet();
		WORKER.execute(() -> {
			try {
				BufferedImage img = Pictures.fromJpeg(jpeg, 1024);
				Minecraft.getInstance().execute(() -> {
					Party p = parties.get(from);
					if (state != State.CONNECTED || p == null || !p.camera) return;
					p.film().show(img);
					framesShown++;
				});
			} catch (IOException e) {
				ResurgencePhone.LOG.debug("Bad video frame", e);
			} finally {
				decoding.decrementAndGet();
			}
		});
	}
}
