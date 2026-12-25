package dev.resurgence.phone.client;

import dev.resurgence.phone.ResurgencePhone;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.sound.sampled.SourceDataLine;
import net.minecraft.client.Minecraft;

/** Plays the videos recorded by {@link Video} on the screen of the phone. */
final class Film {
	private Film() {}

	static final Moving PICTURE = new Moving("film");
	private static volatile int session;
	static volatile boolean playing, broken;
	static volatile int at, total;
	private static volatile int jump = -1;
	/** Pictures shown, for the tests. */
	static volatile int shown;

	/** Where the pictures and the sounds are in the file. */
	record Tape(RandomAccessFile file, List<long[]> pictures, List<long[]> sounds) implements AutoCloseable {
		static Tape open(Path path) throws IOException {
			RandomAccessFile f = new RandomAccessFile(path.toFile(), "r");
			try {
				Tape t = new Tape(f, new ArrayList<>(), new ArrayList<>());
				long movi = 4096 - 4; // where Video puts it
				ByteBuffer head = t.bytes(movi - 8, 12);
				int size = head.getInt(4);
				if (head.getInt(0) != 0x5453494C || head.getInt(8) != 0x69766F6D || size < 4) throw new IOException("Not a video of the phone");
				ByteBuffer top = t.bytes(movi + size, 8);
				if (top.getInt(0) != 0x31786469) throw new IOException("Video without its list");
				ByteBuffer list = t.bytes(movi + size + 8, Math.clamp(top.getInt(4), 0, 4_000_000));
				while (list.remaining() >= 16) {
					int kind = list.getInt();
					list.getInt();
					long[] piece = {movi + (list.getInt() & 0xFFFFFFFFL) + 8, list.getInt()};
					(kind == 0x63643030 ? t.pictures : t.sounds).add(piece);
				}
				if (t.pictures.isEmpty()) throw new IOException("Empty video");
				return t;
			} catch (IOException | RuntimeException e) {
				f.close();
				throw e instanceof IOException io ? io : new IOException(e);
			}
		}

		private ByteBuffer bytes(long at, int n) throws IOException {
			if (n < 0 || n > 8_000_000) throw new IOException("Broken video");
			byte[] d = new byte[n];
			file.seek(at);
			file.readFully(d);
			return ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
		}

		byte[] read(long[] piece) throws IOException {
			return bytes(piece[0], (int) piece[1]).array();
		}

		@Override
		public void close() throws IOException {
			file.close();
		}
	}

	/** The first picture and the length in seconds. */
	static BufferedImage cover(Path path) throws IOException {
		try (Tape t = Tape.open(path)) {
			return Pictures.fromJpeg(t.read(t.pictures.getFirst()), 2048);
		}
	}

	static void open(String name) {
		int mine = ++session;
		PICTURE.hide();
		at = total = shown = 0;
		jump = -1;
		playing = true;
		broken = false;
		Path path = Store.videoDir().resolve(name);
		Thread t = new Thread(() -> play(path, mine), "Resurgence Phone film");
		t.setDaemon(true);
		t.start();
	}

	static void close() {
		session++;
		playing = false;
	}

	static void toggle() {
		if (!playing && at >= total - 1) jump = 0;
		playing = !playing;
	}

	static void seek(double part) {
		jump = (int) Math.clamp(part * total, 0, Math.max(0, total - 1));
	}

	/** With the volume of the phone. */
	private static byte[] loud(byte[] pcm) {
		int percent = Store.settings.media;
		for (int i = 0; percent < 100 && i + 1 < pcm.length; i += 2) {
			int s = (short) (pcm[i] & 0xFF | pcm[i + 1] << 8) * percent / 100;
			pcm[i] = (byte) s;
			pcm[i + 1] = (byte) (s >> 8);
		}
		return pcm;
	}

	private static void play(Path path, int mine) {
		SourceDataLine line = null;
		try (Tape tape = Tape.open(path)) {
			total = tape.pictures.size();
			int heard = 0, drawn = -1, base = 0;
			byte[] before = null;
			long clock = System.nanoTime();
			boolean running = false;
			if (tape.sounds.size() >= total && Voice.testSpeaker == null) {
				try {
					line = Devices.speaker(Video.SAMPLES * 2 * 6);
				} catch (Exception e) {
					ResurgencePhone.LOG.warn("Speaker not available", e);
					line = null;
				}
			}
			while (session == mine) {
				int to = jump;
				if (to >= 0) {
					jump = -1;
					at = to;
					running = false;
					drawn = -1;
				}
				if (!playing) {
					if (running && line != null) {
						line.stop();
						line.flush();
					}
					running = false;
					if (drawn == at) {
						Thread.sleep(20);
						continue;
					}
				} else if (!running) {
					running = true;
					base = heard = at;
					clock = System.nanoTime();
					if (line != null) {
						line.flush();
						line.start();
					}
				}
				if (running) {
					at = Math.min(total - 1, base + (int) ((System.nanoTime() - clock) * Video.FPS / 1_000_000_000L));
					// the sound is given a little before its moment, without waiting for the line
					while (line != null && heard < Math.min(total, at + 4) && line.available() >= Video.SAMPLES * 2) {
						byte[] pcm = loud(tape.read(tape.sounds.get(heard++)));
						line.write(pcm, 0, pcm.length & ~1);
					}
				}
				if (at != drawn) {
					drawn = at;
					byte[] jpeg = tape.read(tape.pictures.get(at));
					// the clips of Instacraft have each picture twice
					if (java.util.Arrays.equals(jpeg, before) && PICTURE.w > 0) continue;
					before = jpeg;
					BufferedImage img = Pictures.fromJpeg(jpeg, 2048);
					Minecraft.getInstance().execute(() -> {
						if (session != mine) return;
						PICTURE.show(img);
						shown++;
					});
				} else {
					Thread.sleep(5);
				}
				if (running && at >= total - 1) {
					Thread.sleep(120);
					playing = false;
					Minecraft.getInstance().execute(PhoneUi::dirty);
				}
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (IOException e) {
			ResurgencePhone.LOG.warn("Cannot play the video", e);
			broken = true;
		} finally {
			if (line != null) line.close();
		}
	}
}
