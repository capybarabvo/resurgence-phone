package dev.resurgence.phone.client;

import dev.resurgence.phone.ResurgencePhone;
import java.awt.image.BufferedImage;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sound.sampled.LineUnavailableException;
import net.minecraft.client.Minecraft;

/**
 * Records what the phone camera sees, with the voice of the player, also while the phone is in the left hand.
 * The file is a plain AVI (JPEG pictures and uncompressed sound), which every computer plays without extra programs.
 */
final class Video {
	private Video() {}

	static final int FPS = 24, SAMPLES = Voice.RATE / FPS;
	private static final int MAX_SECONDS = 600;
	private static final long MAX_BYTES = 1_800_000_000L, KEEP_FREE = 600_000_000L;
	/** Pictures wait a little in memory, so that the sound of the same moment has arrived. */
	private static final int BEHIND = 6;

	private record Shot(int slot, byte[] jpeg, BufferedImage image) {}

	/** One recording; all the writing happens on its own thread. */
	private static final class Take {
		final String name = "echo_" + System.currentTimeMillis() + ".avi";
		final long began = System.nanoTime();
		/** The screen of the phone, not the camera. */
		final boolean screen;
		final int w, h;
		final boolean sound = Store.settings.videoSound;
		final LinkedBlockingQueue<Shot> shots = new LinkedBlockingQueue<>();
		final LinkedBlockingQueue<short[]> voice = new LinkedBlockingQueue<>(), friends = new LinkedBlockingQueue<>();
		final AtomicInteger waiting = new AtomicInteger();
		volatile boolean over;
		volatile int end;
		volatile boolean full;
		int slot = -1;
		Thread writer;

		Take(boolean screen) {
			this.screen = screen;
			boolean wide = PhoneView.lying();
			w = screen ? (wide ? Ui.H : Ui.W) * Ui.S : Lens.width;
			h = screen ? (wide ? Ui.W : Ui.H) * Ui.S : Lens.height;
		}
	}

	private static volatile Take take;
	private static Thread last;
	private static long seenPass;
	/** For the tests: pictures recorded and pictures that came too late. */
	static int shots, repeated;

	static boolean on() {
		return take != null;
	}

	static boolean camera() {
		return take != null && !take.screen;
	}

	/** The video that is being recorded is wider than high. */
	static boolean lying() {
		return take != null && take.w > take.h;
	}

	static boolean screen() {
		return take != null && take.screen;
	}

	/** The others of a call, for the recording of the screen. Any thread. */
	static void hear(short[] pcm) {
		Take t = take;
		if (t != null && t.screen && t.sound) t.friends.add(pcm.clone());
	}

	static int seconds() {
		return take == null ? 0 : (int) ((System.nanoTime() - take.began) / 1_000_000_000L);
	}

	static String clock(int s) {
		return String.format("%02d:%02d", s / 60, s % 60);
	}

	static void start(boolean screen) {
		if (take != null) return;
		try {
			Files.createDirectories(Store.videoDir());
			if (Files.getFileStore(Store.videoDir()).getUsableSpace() < KEEP_FREE) {
				PhoneUi.toast(PhoneUi.tr("video.full"));
				return;
			}
		} catch (IOException e) {
			ResurgencePhone.LOG.warn("Cannot save videos here", e);
			PhoneUi.toast(PhoneUi.tr("video.failed"));
			return;
		}
		Take t = take = new Take(screen);
		shots = repeated = 0;
		if (t.sound) run("Resurgence Phone video sound", () -> listen(t));
		last = t.writer = run("Resurgence Phone video file", () -> write(t));
		CallClient.play(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_BIT.value(), 1.4F);
		PhoneUi.dirty();
	}

	/** Ends the recording; the file is closed a moment later. */
	static void stop() {
		Take t = take;
		if (t == null) return;
		take = null;
		t.end = Math.max(1, slotNow(t));
		t.over = true;
		CallClient.play(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_BIT.value(), 1);
		PhoneUi.dirty();
	}

	/** The game is closing: the file must be complete before. */
	static void finish() {
		stop();
		try {
			if (last != null) last.join(8_000);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private static int slotNow(Take t) {
		return (int) ((System.nanoTime() - t.began) * FPS / 1_000_000_000L);
	}

	/** Called every frame, after the camera. */
	static void capture() {
		Take t = take;
		if (t == null) return;
		if (t.full || seconds() >= MAX_SECONDS || !t.writer.isAlive()) {
			if (t.full || t.writer.isAlive()) PhoneUi.toast(PhoneUi.tr(t.full ? "video.full" : "video.long"));
			stop();
			return;
		}
		int slot = slotNow(t);
		if (t.screen) {
			long stamp = Mirror.stamp(40);
			if (slot <= t.slot || stamp == seenPass || t.waiting.get() > 2 || !PhoneView.visible()) return;
			t.waiting.incrementAndGet(); // before the picture is made: one at a time is enough work
			if (!Mirror.read(t.w, t.h, image -> t.shots.add(new Shot(slot, null, image)))) {
				t.waiting.decrementAndGet();
				return;
			}
			t.slot = slot;
			seenPass = stamp;
			return;
		}
		if (slot <= t.slot || Lens.passCount == seenPass || t.waiting.get() > 4 || Lens.readyW != t.w || Lens.readyH != t.h) return;
		t.slot = slot;
		seenPass = Lens.passCount;
		Lens.read(1, image -> {
			if (t.over) return;
			t.waiting.incrementAndGet();
			t.shots.add(new Shot(slot, null, image));
		});
	}

	private static Thread run(String name, Runnable r) {
		Thread t = new Thread(r, name);
		t.setDaemon(true);
		t.start();
		return t;
	}

	private static void listen(Take t) {
		Devices.Microphone line = null;
		try {
			if (Voice.testMicrophone == null) line = Devices.Microphone.open();
			while (!t.over) {
				if (line == null) {
					t.voice.add(Voice.testMicrophone.get());
					Thread.sleep(20);
					continue;
				}
				short[] pcm = new short[Voice.FRAME];
				if (!line.read(pcm)) throw new LineUnavailableException("The microphone has gone away");
				t.voice.add(pcm);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (Exception e) {
			ResurgencePhone.LOG.warn("Microphone not available", e);
			Minecraft.getInstance().execute(() -> PhoneUi.toast(PhoneUi.tr("video.mute")));
		} finally {
			if (line != null) line.close();
		}
	}

	/** The samples of one picture; silence where the microphone gave nothing. */
	private static final class Sound {
		private final short[] ring = new short[Voice.RATE * 2];
		private int from, size;

		void fill(LinkedBlockingQueue<short[]> in) {
			for (short[] pcm; (pcm = in.poll()) != null; ) {
				for (short s : pcm) {
					if (size == ring.length) {
						from = (from + 1) % ring.length;
						size--;
					}
					ring[(from + size++) % ring.length] = s;
				}
			}
		}

		byte[] next() {
			// more than half a second behind the pictures: come closer
			int extra = size - Voice.RATE / 2;
			if (extra > 0) {
				from = (from + extra) % ring.length;
				size -= extra;
			}
			byte[] out = new byte[SAMPLES * 2];
			for (int i = 0; i < SAMPLES && size > 0; i++, size--) {
				short s = ring[from];
				from = (from + 1) % ring.length;
				out[i * 2] = (byte) s;
				out[i * 2 + 1] = (byte) (s >> 8);
			}
			return out;
		}
	}

	private static byte[] mix(byte[] a, byte[] b) {
		for (int i = 0; i < a.length; i += 2) {
			int s = Math.clamp((a[i] & 0xFF | a[i + 1] << 8) + (b[i] & 0xFF | b[i + 1] << 8), -32768, 32767);
			a[i] = (byte) s;
			a[i + 1] = (byte) (s >> 8);
		}
		return a;
	}

	private static void write(Take t) {
		Path file = Store.videoDir().resolve(t.name);
		float quality = new float[] {0.65F, 0.75F, 0.82F}[Math.clamp(Store.settings.quality, 0, 2)];
		BufferedImage first = null;
		int count = 0;
		try (Avi avi = new Avi(file, t.w, t.h, t.sound)) {
			ArrayDeque<Shot> ready = new ArrayDeque<>();
			Sound sound = new Sound(), friends = new Sound();
			byte[] shown = null;
			while (true) {
				Shot s = t.shots.poll(20, TimeUnit.MILLISECONDS);
				if (s != null) {
					if (first == null) first = s.image;
					ready.add(new Shot(s.slot, Pictures.toJpeg(s.image, quality), null));
					t.waiting.decrementAndGet();
				}
				sound.fill(t.voice);
				friends.fill(t.friends);
				boolean closing = t.over && t.shots.isEmpty();
				int until = closing ? t.end : slotNow(t) - BEHIND;
				// one picture for each moment: when there is no new one the old one stays
				while (count < until && (!ready.isEmpty() || closing && shown != null)) {
					boolean fresh = false;
					while (!ready.isEmpty() && (shown == null || ready.peek().slot <= count)) {
						shown = ready.poll().jpeg;
						fresh = true;
					}
					if (fresh) shots++;
					else repeated++;
					avi.picture(shown);
					if (t.sound) avi.sound(t.screen ? mix(sound.next(), friends.next()) : sound.next());
					count++;
				}
				if (closing) break;
				if (avi.size() > MAX_BYTES || count % 240 == 239 && Files.getFileStore(file).getUsableSpace() < KEEP_FREE / 2) t.full = true;
			}
		} catch (IOException e) {
			ResurgencePhone.LOG.warn("Cannot write the video", e);
			Minecraft.getInstance().execute(() -> PhoneUi.toast(PhoneUi.tr("video.failed")));
			if (count == 0) return;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		BufferedImage cover = first;
		if (cover == null) {
			try {
				Files.deleteIfExists(file);
			} catch (IOException e) {
				ResurgencePhone.LOG.debug("Empty video", e);
			}
			return;
		}
		Minecraft.getInstance().execute(() -> {
			Store.newVideo(t.name, cover);
			PhoneUi.toast(PhoneUi.tr("video.saved"));
		});
	}

	/** Writes an AVI file with one picture and its sound after the other. */
	static final class Avi implements AutoCloseable {
		private static final int HEAD = 4096;
		private final RandomAccessFile file;
		private final OutputStream out;
		private final int w, h;
		private final boolean sound;
		private final List<long[]> index = new ArrayList<>();
		private long at = 4;
		private int pictures, largest;

		Avi(Path path, int w, int h, boolean sound) throws IOException {
			this.w = w;
			this.h = h;
			this.sound = sound;
			file = new RandomAccessFile(path.toFile(), "rw");
			file.setLength(0);
			file.write(new byte[HEAD]);
			out = new BufferedOutputStream(Channels.newOutputStream(file.getChannel()), 1 << 17);
		}

		long size() {
			return HEAD + at;
		}

		void picture(byte[] jpeg) throws IOException {
			chunk(0, jpeg);
			pictures++;
			largest = Math.max(largest, jpeg.length);
		}

		void sound(byte[] pcm) throws IOException {
			chunk(1, pcm);
		}

		private void chunk(int stream, byte[] data) throws IOException {
			index.add(new long[] {stream, at, data.length});
			out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).put(id(stream)).putInt(data.length).array());
			out.write(data);
			if (data.length % 2 == 1) out.write(0);
			at += 8 + data.length + data.length % 2;
		}

		private static byte[] id(int stream) {
			return (stream == 0 ? "00dc" : "01wb").getBytes(StandardCharsets.US_ASCII);
		}

		private static void tag(ByteBuffer b, String s) {
			b.put(s.getBytes(StandardCharsets.US_ASCII));
		}

		@Override
		public void close() throws IOException {
			try {
				ByteBuffer idx = ByteBuffer.allocate(8 + index.size() * 16).order(ByteOrder.LITTLE_ENDIAN);
				tag(idx, "idx1");
				idx.putInt(index.size() * 16);
				for (long[] e : index) idx.put(id((int) e[0])).putInt(0x10).putInt((int) e[1]).putInt((int) e[2]);
				out.write(idx.array());
				out.flush();
				ByteBuffer b = ByteBuffer.allocate(HEAD).order(ByteOrder.LITTLE_ENDIAN);
				tag(b, "RIFF");
				b.putInt((int) (file.length() - 8));
				tag(b, "AVI LIST");
				int streams = sound ? 2 : 1, video = 4 + 8 + 56 + 8 + 40, audio = 4 + 8 + 56 + 8 + 16;
				b.putInt(4 + 8 + 56 + 8 + video + (sound ? 8 + audio : 0));
				tag(b, "hdrlavih");
				b.putInt(56).putInt(1_000_000 / FPS).putInt(largest * FPS + Voice.RATE * 2).putInt(0).putInt(0x110).putInt(pictures).putInt(0)
						.putInt(streams).putInt(largest + 8).putInt(w).putInt(h).putLong(0).putLong(0);
				tag(b, "LIST");
				b.putInt(video);
				tag(b, "strlstrh");
				b.putInt(56);
				tag(b, "vidsMJPG");
				b.putInt(0).putInt(0).putInt(0).putInt(1).putInt(FPS).putInt(0).putInt(pictures).putInt(largest).putInt(-1).putInt(0)
						.putShort((short) 0).putShort((short) 0).putShort((short) w).putShort((short) h);
				tag(b, "strf");
				b.putInt(40).putInt(40).putInt(w).putInt(h).putShort((short) 1).putShort((short) 24);
				tag(b, "MJPG");
				b.putInt(w * h * 3).putInt(0).putInt(0).putInt(0).putInt(0);
				if (sound) {
					tag(b, "LIST");
					b.putInt(audio);
					tag(b, "strlstrh");
					b.putInt(56);
					tag(b, "auds");
					b.putInt(1).putInt(0).putInt(0).putInt(0).putInt(1).putInt(Voice.RATE).putInt(0).putInt(pictures * SAMPLES).putInt(SAMPLES * 2).putInt(-1).putInt(2).putLong(0);
					tag(b, "strf");
					b.putInt(16).putShort((short) 1).putShort((short) 1).putInt(Voice.RATE).putInt(Voice.RATE * 2).putShort((short) 2).putShort((short) 16);
				}
				tag(b, "JUNK");
				b.putInt(HEAD - 12 - b.position() - 4);
				b.position(HEAD - 12);
				tag(b, "LIST");
				b.putInt((int) at);
				tag(b, "movi");
				file.seek(0);
				file.write(b.array());
			} finally {
				file.close();
			}
		}
	}
}
