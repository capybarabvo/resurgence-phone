package dev.resurgence.phone.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.resurgence.phone.ResurgencePhone;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/** The call seen from this player: state, outgoing video, incoming video. Main thread only. */
public final class CallClient {
	private CallClient() {}

	public enum State { NONE, RINGING, INCOMING, CONNECTED }

	static final Identifier VIDEO = ResurgencePhone.id("peer");
	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Resurgence Phone video");
		t.setDaemon(true);
		return t;
	});

	static State state = State.NONE;
	static UUID peer;
	static String name = "";
	static boolean video, outgoing, muted, speaker, camera, peerCamera, peerMuted;
	static long started;
	static int videoW, videoH;
	static int framesSent, framesShown;
	static long bytesSent;
	private static boolean cameraSent;
	private static DynamicTexture texture;
	private static long lastFrame, seenPass;
	private static final AtomicInteger encoding = new AtomicInteger(), decoding = new AtomicInteger();
	private static int ringTicks;
	private static boolean refused;
	private static final int MAX_FRAME = 30_000;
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
		int s = seconds();
		return String.format("%02d:%02d", s / 60, s % 60);
	}

	private static boolean act(String event, boolean flag) {
		return peer != null && Friends.call(peer, call, event, flag);
	}

	private static void begin(State next, UUID who, String id, boolean withVideo) {
		state = next;
		outgoing = next == State.RINGING;
		peer = who;
		call = id;
		name = Store.contact(who) == null ? "?" : Store.contact(who).name;
		video = camera = cameraSent = withVideo;
		muted = speaker = peerMuted = peerCamera = refused = false;
		videoW = ringTicks = 0;
		began = System.currentTimeMillis();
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
		begin(State.RINGING, id, UUID.randomUUID().toString(), withVideo);
		act("dial", withVideo);
	}

	static void accept() {
		if (state != State.INCOMING) return;
		act("accept", camera);
		cameraSent = camera;
		connected(video);
	}

	static void hangup() {
		if (!active()) return;
		refused = state == State.INCOMING;
		act(refused ? "decline" : "hangup", false);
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

	private static void connected(boolean theirCamera) {
		state = State.CONNECTED;
		started = System.currentTimeMillis();
		peerCamera = theirCamera;
		Voice.muted = false;
		Voice.volume = 1;
		Voice.start(peer);
		play(SoundEvents.AMETHYST_BLOCK_RESONATE, 1.4F);
		PhoneUi.showCall();
	}

	/** Closes the call on this side and writes it in the recents. */
	private static void end(String why) {
		Store.CallEntry e = new Store.CallEntry();
		e.id = peer.toString();
		e.name = name;
		e.outgoing = outgoing;
		e.video = video;
		e.time = System.currentTimeMillis();
		e.seconds = seconds();
		e.missed = state == State.INCOMING && !refused;
		Store.addCall(e);
		Voice.stop();
		state = State.NONE;
		videoW = 0;
		camera = cameraSent = false;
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
					connected(flag);
				}
			} else if (active()) {
				Friends.call(from, id, "busy", false);
			} else {
				begin(State.INCOMING, from, id, flag);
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
				if (state == State.RINGING) connected(flag);
			}
			case "decline" -> end("declined");
			case "busy" -> end("busy");
			case "away" -> end("unreachable");
			case "hangup" -> end("ended");
			case "camera" -> {
				peerCamera = flag;
				if (!flag) videoW = 0;
			}
			case "mute" -> peerMuted = flag;
			default -> { }
		}
	}

	/** The direct link with a friend opened or closed. */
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
		long waiting = System.currentTimeMillis() - began;
		if (state == State.RINGING && waiting > 30_000) {
			act("hangup", false);
			end("no_answer");
			return;
		}
		if (state == State.INCOMING && waiting > 35_000) {
			end("no_answer");
			return;
		}
		// the peer must know when the camera stops, also when the phone goes back in the pocket
		boolean now = camera && PhoneView.visible();
		if (now != cameraSent && state != State.INCOMING) {
			cameraSent = now;
			act("camera", now);
		}
		if (state == State.CONNECTED && seconds() > 0) PhoneUi.dirtySlow();
	}

	/** Called every frame: sends one picture when a new one is ready and the previous one has left. */
	static void stream() {
		if (state != State.CONNECTED || !cameraSent || Lens.passCount == seenPass || encoding.get() > 0) return;
		int q = Store.settings.quality;
		int slow = Link.pressure(peer); // 0 when the friend receives everything, up to 3
		long gap = 1_000_000_000L / new int[] {8, 12, 18}[q] * (2 + slow) / 2;
		long now = System.nanoTime();
		if (now - lastFrame < gap) return;
		lastFrame = now;
		seenPass = Lens.passCount;
		float quality = new float[] {0.4F, 0.55F, 0.8F}[q] - slow * 0.1F;
		encoding.incrementAndGet();
		long pass = Lens.passCount;
		boolean[] started = {false};
		Lens.read(q == 0 ? 4 : 2, image -> {
			started[0] = true;
			WORKER.execute(() -> {
				try {
					byte[] data = Pictures.toJpeg(image, quality);
					if (data.length > MAX_FRAME) data = Pictures.toJpeg(image, 0.25F);
					byte[] ready = data;
					if (ready.length <= MAX_FRAME) {
						Minecraft.getInstance().execute(() -> {
							if (state == State.CONNECTED && cameraSent) {
								Link.video(peer, ready);
								framesSent++;
								bytesSent += ready.length;
							}
						});
					}
				} catch (IOException e) {
					ResurgencePhone.LOG.warn("Cannot encode video", e);
				} finally {
					encoding.set(0);
				}
			});
		});
		if (Lens.readyW == 0) encoding.set(0);
	}

	/** A readback can be lost when the picture size changes; do not wait forever. */
	static void unblock() {
		if (encoding.get() > 0 && System.nanoTime() - lastFrame > 1_000_000_000L) encoding.set(0);
	}

	static void onFrame(byte[] jpeg) {
		if (state != State.CONNECTED || decoding.get() > 2) return;
		decoding.incrementAndGet();
		WORKER.execute(() -> {
			try {
				BufferedImage img = Pictures.fromJpeg(jpeg, 1024);
				Minecraft.getInstance().execute(() -> show(img));
			} catch (IOException e) {
				ResurgencePhone.LOG.debug("Bad video frame", e);
			} finally {
				decoding.decrementAndGet();
			}
		});
	}

	private static void show(BufferedImage img) {
		if (state != State.CONNECTED || !peerCamera) return;
		int w = img.getWidth(), h = img.getHeight();
		if (texture == null || texture.getPixels().getWidth() != w || texture.getPixels().getHeight() != h) {
			texture = new DynamicTexture(() -> "Resurgence Phone video", new NativeImage(w, h, false));
			Minecraft.getInstance().getTextureManager().register(VIDEO, texture); // closes the old one
		}
		Pictures.copy(img, texture.getPixels(), true);
		texture.upload();
		framesShown++;
		if (videoW != w || videoH != h) PhoneUi.dirty();
		videoW = w;
		videoH = h;
	}
}
