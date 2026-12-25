package dev.resurgence.phone.client;

import dev.resurgence.phone.ResurgencePhone;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;

/** The voice of a call. The microphone is open only while a call is connected and not muted. */
final class Voice {
	private Voice() {}

	static final int RATE = 24_000, FRAME = RATE / 50; // 20 ms
	static final AudioFormat FORMAT = new AudioFormat(RATE, 16, 1, true, false);
	private static final int[] STEP = new int[89];
	private static final int[] INDEX = {-1, -1, -1, -1, 2, 4, 6, 8};

	static {
		// the standard IMA ADPCM step table
		String t = "7 8 9 10 11 12 13 14 16 17 19 21 23 25 28 31 34 37 41 45 50 55 60 66 73 80 88 97 107 118 130 143 157 173 190 209 230 253 279 307 337 371 408 449 494 544 598 658 724 796 876 963 1060 1166 1282 1411 1552 1707 1878 2066 2272 2499 2749 3024 3327 3660 4026 4428 4871 5358 5894 6484 7132 7845 8630 9493 10442 11487 12635 13899 15289 16818 18500 20350 22385 24623 27086 29794 32767";
		String[] s = t.split(" ");
		for (int i = 0; i < 89; i++) STEP[i] = Integer.parseInt(s[i]);
	}

	static volatile boolean muted;
	static volatile float volume = 1;
	/** Replaced in tests, so that no real microphone or speaker is touched. */
	static Supplier<short[]> testMicrophone;
	static Consumer<short[]> testSpeaker;

	private static volatile int session;

	/** What came from one of the others and was not played yet. */
	private static final class Queue {
		final ConcurrentSkipListMap<Integer, byte[]> packets = new ConcurrentSkipListMap<>();
		boolean running;

		/** The next 20 ms, or null when there is nothing to hear. */
		byte[] next() {
			// start with a small reserve, drop what is too late
			if (!running && packets.size() < 3) return null;
			while (packets.size() > 12) packets.pollFirstEntry();
			Map.Entry<Integer, byte[]> e = packets.pollFirstEntry();
			running = e != null;
			return running ? e.getValue() : null;
		}
	}

	private static final Map<UUID, Queue> INCOMING = new ConcurrentHashMap<>();

	static void start() {
		int mine = ++session;
		INCOMING.clear();
		thread("Resurgence Phone microphone", () -> capture(mine));
		thread("Resurgence Phone speaker", () -> play(mine));
	}

	static void stop() {
		session++;
	}

	static void receive(UUID from, int seq, byte[] data) {
		Queue q = INCOMING.computeIfAbsent(from, id -> new Queue());
		if (data.length == FRAME / 2 + 3 && q.packets.size() < 100) q.packets.put(seq, data);
	}

	private static void thread(String name, Runnable r) {
		Thread t = new Thread(r, name);
		t.setDaemon(true);
		t.start();
	}

	private static void capture(int mine) {
		int seq = 0, tail = 0;
		boolean told = false;
		Devices.Microphone line = null;
		try {
			short[] pcm = new short[FRAME];
			while (session == mine) {
				if (muted) {
					if (line != null) {
						line.close(); // really off: the system's microphone light goes out
						line = null;
					}
					Thread.sleep(50);
					continue;
				}
				if (testMicrophone != null) {
					pcm = testMicrophone.get();
					Thread.sleep(20);
				} else {
					if (line != null && !line.name.equals(Store.settings.microphone)) {
						line.close(); // another one was chosen during the call
						line = null;
						told = false;
					}
					try {
						if (line == null) line = Devices.Microphone.open();
						if (!line.read(pcm)) throw new LineUnavailableException("The microphone has gone away");
					} catch (LineUnavailableException e) {
						if (line != null) line.close();
						line = null;
						if (!told) {
							ResurgencePhone.LOG.warn("Microphone not available", e);
							net.minecraft.client.Minecraft.getInstance().execute(() -> PhoneUi.toast(PhoneUi.tr("no_microphone")));
						}
						told = true;
						Thread.sleep(1000); // it can be plugged in, or another one chosen
						continue;
					}
				}
				tail = Devices.loudness(pcm) > Devices.QUIET ? 15 : tail - 1; // silence is not sent
				if (tail > 0) {
					byte[] packet = encode(pcm);
					for (UUID to : CallClient.talking) Link.audio(to, seq, packet);
				}
				seq++;
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (Exception e) {
			ResurgencePhone.LOG.warn("Microphone not available", e);
		} finally {
			if (line != null) line.close();
		}
	}

	private static void play(int mine) {
		SourceDataLine line = null;
		String chosen = null;
		try {
			byte[] raw = new byte[FRAME * 2];
			int[] sum = new int[FRAME];
			short[] pcm = new short[FRAME];
			while (session == mine) {
				boolean any = false;
				java.util.Arrays.fill(sum, 0);
				for (Map.Entry<UUID, Queue> e : INCOMING.entrySet()) {
					byte[] next = e.getValue().next();
					if (next == null || !CallClient.talking.contains(e.getKey()) || CallClient.silenced.contains(e.getKey())) continue;
					short[] one = decode(next);
					for (int i = 0; i < FRAME; i++) sum[i] += one[i];
					any = true;
				}
				if (!any) {
					Thread.sleep(10);
					continue;
				}
				for (int i = 0; i < FRAME; i++) pcm[i] = (short) Math.clamp(sum[i], -32768, 32767);
				Video.hear(pcm);
				if (testSpeaker != null) {
					testSpeaker.accept(pcm.clone());
					Thread.sleep(18);
					continue;
				}
				String wanted = Store.settings.speaker;
				if (!wanted.equals(chosen)) {
					if (line != null) line.close();
					line = null;
					chosen = wanted;
					try {
						line = Devices.speaker(FRAME * 2 * 6);
						line.start();
					} catch (LineUnavailableException e) {
						ResurgencePhone.LOG.warn("Speaker not available", e);
						net.minecraft.client.Minecraft.getInstance().execute(() -> PhoneUi.toast(PhoneUi.tr("no_speaker")));
					}
				}
				if (line == null) {
					Thread.sleep(18);
					continue;
				}
				float v = volume;
				for (int i = 0; i < FRAME; i++) {
					int s = Math.clamp((int) (pcm[i] * v), -32768, 32767);
					raw[i * 2] = (byte) s;
					raw[i * 2 + 1] = (byte) (s >> 8);
				}
				line.write(raw, 0, raw.length);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (Exception e) {
			ResurgencePhone.LOG.warn("Speaker not available", e);
		} finally {
			if (line != null) line.close();
		}
	}

	/** IMA ADPCM, four bits for each sample; every packet stands alone, so a lost one does no harm to the next. */
	static byte[] encode(short[] pcm) {
		int start = 0, peak = 0;
		for (int i = 1; i < 32; i++) peak = Math.max(peak, Math.abs(pcm[i] - pcm[i - 1]));
		while (start < 88 && STEP[start] < peak) start++;
		// the first step decides how clear the whole packet is: the best of a few
		byte[] best = null;
		long least = Long.MAX_VALUE;
		for (int less = 0; less <= 16; less += 4) {
			byte[] one = encode(pcm, Math.max(0, start - less));
			short[] back = decode(one);
			long wrong = 0;
			for (int i = 0; i < FRAME; i++) wrong += (long) (back[i] - pcm[i]) * (back[i] - pcm[i]);
			if (wrong < least) {
				least = wrong;
				best = one;
			}
		}
		return best;
	}

	private static byte[] encode(short[] pcm, int index) {
		byte[] out = new byte[3 + FRAME / 2];
		int value = pcm[0];
		out[0] = (byte) value;
		out[1] = (byte) (value >> 8);
		out[2] = (byte) index;
		for (int i = 0; i < FRAME; i++) {
			int step = STEP[index], diff = pcm[i] - value, code = 0;
			if (diff < 0) {
				code = 8;
				diff = -diff;
			}
			int delta = step >> 3;
			if (diff >= step) { code |= 4; diff -= step; delta += step; }
			if (diff >= step >> 1) { code |= 2; diff -= step >> 1; delta += step >> 1; }
			if (diff >= step >> 2) { code |= 1; delta += step >> 2; }
			value = Math.clamp((code & 8) != 0 ? value - delta : value + delta, -32768, 32767);
			index = Math.clamp(index + INDEX[code & 7], 0, 88);
			out[3 + i / 2] |= (byte) (code << (i % 2 * 4));
		}
		return out;
	}

	static short[] decode(byte[] in) {
		short[] pcm = new short[FRAME];
		int value = in[0] & 0xFF | in[1] << 8, index = Math.clamp(in[2], 0, 88);
		for (int i = 0; i < FRAME; i++) {
			int code = in[3 + i / 2] >> (i % 2 * 4) & 15, step = STEP[index], delta = step >> 3;
			if ((code & 4) != 0) delta += step;
			if ((code & 2) != 0) delta += step >> 1;
			if ((code & 1) != 0) delta += step >> 2;
			value = Math.clamp((code & 8) != 0 ? value - delta : value + delta, -32768, 32767);
			index = Math.clamp(index + INDEX[code & 7], 0, 88);
			pcm[i] = (short) value;
		}
		return pcm;
	}
}
