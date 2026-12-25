package dev.resurgence.phone.client;

import dev.resurgence.phone.ResurgencePhone;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Line;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.TargetDataLine;

/** The microphones and speakers of this computer, and the ones chosen in the settings. An empty name is the system's own choice. */
final class Devices {
	private Devices() {}

	/** Sound weaker than this is taken for silence. */
	static final int QUIET = 90;
	/** How much louder the microphone can be made, in the order of the settings. */
	static final int[] BOOST = {100, 150, 200, 300, 500};

	/** What the settings show; looked up on another thread, because the drivers can be slow. */
	static volatile List<String> microphones = List.of(), speakers = List.of();
	private static volatile boolean looking;

	static void refresh() {
		if (looking) return;
		looking = true;
		thread("devices", () -> {
			try {
				microphones = names(TargetDataLine.class);
				speakers = names(SourceDataLine.class);
			} catch (RuntimeException e) {
				ResurgencePhone.LOG.warn("Cannot list the sound devices", e);
			} finally {
				looking = false;
				net.minecraft.client.Minecraft.getInstance().execute(PhoneUi::dirty);
			}
		});
	}

	private static List<String> names(Class<? extends Line> kind) {
		List<String> out = new ArrayList<>();
		Line.Info any = new Line.Info(kind);
		for (Mixer.Info info : AudioSystem.getMixerInfo()) {
			// on Windows and Linux the first one only stands for the system's own choice
			if (system(info) || out.contains(info.getName()) || !supports(info, any)) continue;
			out.add(info.getName());
		}
		return List.copyOf(out);
	}

	private static boolean supports(Mixer.Info info, Line.Info line) {
		Mixer m = AudioSystem.getMixer(info);
		return line.getLineClass() == TargetDataLine.class ? m.isLineSupported(line) : m.isLineSupported(line) && !info.getName().equals("Gervill");
	}

	private static boolean system(Mixer.Info info) {
		// DirectSound gives this device no text of its own but a name in the language of the system
		return info.getName().startsWith("Primary Sound") || info.getName().startsWith("default [") || info.getDescription().startsWith("Direct Audio Device: DirectSound") && first(info);
	}

	private static boolean first(Mixer.Info info) {
		Mixer m = AudioSystem.getMixer(info);
		boolean records = m.isLineSupported(new Line.Info(TargetDataLine.class));
		Line.Info same = new Line.Info(records ? TargetDataLine.class : SourceDataLine.class);
		for (Mixer.Info o : AudioSystem.getMixerInfo())
			if (o.getDescription().equals(info.getDescription()) && AudioSystem.getMixer(o).isLineSupported(same)) return o.equals(info);
		return false;
	}

	/** The mixers to try: the chosen one, then the system's own choice when that one is gone. */
	private static List<Mixer.Info> choice(String name, Class<? extends Line> kind) {
		List<Mixer.Info> out = new ArrayList<>();
		if (!name.isEmpty())
			for (Mixer.Info info : AudioSystem.getMixerInfo()) if (info.getName().equals(name) && supports(info, new Line.Info(kind))) out.add(info);
		out.add(null);
		return out;
	}

	private static Line line(Mixer.Info info, DataLine.Info what) throws LineUnavailableException {
		return info == null ? AudioSystem.getLine(what) : AudioSystem.getMixer(info).getLine(what);
	}

	static SourceDataLine speaker(int buffer) throws LineUnavailableException {
		Exception last = null;
		for (Mixer.Info info : choice(Store.settings.speaker, SourceDataLine.class)) {
			SourceDataLine line = null;
			try {
				line = (SourceDataLine) line(info, new DataLine.Info(SourceDataLine.class, Voice.FORMAT));
				line.open(Voice.FORMAT, buffer);
				return line;
			} catch (LineUnavailableException | RuntimeException e) {
				if (line != null) line.close();
				last = e;
			}
		}
		throw unavailable(last);
	}

	private static LineUnavailableException unavailable(Exception why) {
		LineUnavailableException e = new LineUnavailableException("No device could be opened");
		if (why != null) e.initCause(why);
		return e;
	}

	/** An open microphone, whatever it speaks turned into the sound of the calls. */
	/** Makes a voice clear: no rumble, less noise between the words, always about as loud, and never cut at the top. */
	static final class Clean {
		private static final int TAPS = 31;
		private static final double[] LOW = new double[TAPS];
		/** High pass at 90 Hz. */
		private static final double A1, A2, B;

		static {
			double sum = 0;
			for (int i = 0; i < TAPS; i++) {
				double t = i - TAPS / 2, x = Math.PI * 0.46 * t;
				LOW[i] = (t == 0 ? 1 : Math.sin(x) / x) * (0.54 + 0.46 * Math.cos(2 * Math.PI * t / (TAPS - 1)));
				sum += LOW[i];
			}
			for (int i = 0; i < TAPS; i++) LOW[i] /= sum;
			double w = 2 * Math.PI * 90 / Voice.RATE, alpha = Math.sin(w) / Math.sqrt(2), a0 = 1 + alpha;
			A1 = -2 * Math.cos(w) / a0;
			A2 = (1 - alpha) / a0;
			B = (1 + Math.cos(w)) / 2 / a0;
		}

		private double[] before = new double[TAPS - 1];
		private double x1, x2, y1, y2, floor = 60, gain = 1, open = 1, last = 1;
		private int hold;

		/** Half of the samples; what is too high for them is taken away first, or it would be heard as a whistle. */
		void halve(byte[] raw, int channels, short[] out) {
			int n = out.length * 2;
			double[] in = Arrays.copyOf(before, TAPS - 1 + n);
			for (int i = 0; i < n; i++) {
				int sum = 0;
				for (int c = 0; c < channels; c++) {
					int at = (i * channels + c) * 2;
					sum += (short) (raw[at] & 0xFF | raw[at + 1] << 8);
				}
				in[TAPS - 1 + i] = sum / (double) channels;
			}
			for (int i = 0; i < out.length; i++) {
				double v = 0;
				for (int k = 0; k < TAPS; k++) v += in[i * 2 + 1 + k] * LOW[k];
				out[i] = (short) Math.clamp(Math.round(v), -32768, 32767);
			}
			before = Arrays.copyOfRange(in, n, n + TAPS - 1);
		}

		void run(short[] pcm, double boost) {
			double[] v = new double[pcm.length];
			double sum = 0;
			for (int i = 0; i < v.length; i++) {
				double x = pcm[i], y = B * (x - 2 * x1 + x2) - A1 * y1 - A2 * y2;
				x2 = x1;
				x1 = x;
				y2 = y1;
				y1 = y;
				v[i] = y;
				sum += y * y;
			}
			double loud = Math.sqrt(sum / v.length);
			// what is always there is noise; it falls at once and rises slowly
			floor = loud < floor ? floor * 0.8 + loud * 0.2 : Math.min(400, floor * 1.004 + 0.02);
			if (loud > floor * 2.5 && loud * boost > QUIET / 2.0) {
				hold = 12;
				double want = Math.clamp(3200 / loud, 0.5, 4);
				gain += (want - gain) * (want < gain ? 0.12 : 0.03);
			} else hold--;
			open += ((hold > 0 ? 1 : 0.25) - open) * (hold > 0 ? 0.7 : 0.15);
			double to = gain * open * boost;
			for (int i = 0; i < v.length; i++) {
				double s = v[i] * (last + (to - last) * (i + 1) / v.length), a = Math.abs(s);
				if (a > 20_000) s = Math.signum(s) * (20_000 + 12_000 * Math.tanh((a - 20_000) / 12_000));
				pcm[i] = (short) Math.round(s);
			}
			last = to;
		}
	}

	static final class Microphone implements AutoCloseable {
		// what most microphones know first, then what is left for the difficult ones
		private static final int[][] FORMATS = {{48_000, 1}, {48_000, 2}, {Voice.RATE, 1}, {44_100, 1}, {44_100, 2}, {16_000, 1}};
		private final TargetDataLine line;
		private final int channels, frames;
		private final byte[] raw;
		private final Clean clean = new Clean();
		/** Which one of the settings this is. */
		final String name;

		private Microphone(TargetDataLine line, int rate, int channels, String name) {
			this.line = line;
			this.channels = channels;
			this.name = name;
			frames = rate / 50;
			raw = new byte[frames * channels * 2];
		}

		static Microphone open() throws LineUnavailableException {
			String name = Store.settings.microphone;
			Exception last = null;
			for (Mixer.Info info : choice(name, TargetDataLine.class)) {
				for (int[] f : FORMATS) {
					AudioFormat format = new AudioFormat(f[0], 16, f[1], true, false);
					TargetDataLine line = null;
					try {
						line = (TargetDataLine) line(info, new DataLine.Info(TargetDataLine.class, format));
						line.open(format, f[0] / 50 * f[1] * 2 * 8);
						line.start();
						return new Microphone(line, f[0], f[1], name);
					} catch (LineUnavailableException | RuntimeException e) {
						if (line != null) line.close();
						last = e;
					}
				}
			}
			throw unavailable(last);
		}

		/** The next 20 ms; false when the device has gone away. */
		boolean read(short[] pcm) {
			if (line.read(raw, 0, raw.length) < raw.length) return false;
			if (frames == pcm.length * 2) clean.halve(raw, channels, pcm);
			else convert(raw, frames, channels, pcm);
			clean.run(pcm, Store.settings.boost / 100.0);
			return true;
		}

		@Override
		public void close() {
			line.close();
		}
	}

	/** One channel out of many and as many samples as wanted, each the mean of the ones it covers. */
	static void convert(byte[] raw, int frames, int channels, short[] out) {
		double each = frames / (double) out.length;
		for (int i = 0; i < out.length; i++) {
			double from = i * each, to = from + each, sum = 0;
			for (int f = (int) from; f < Math.min(frames, Math.ceil(to - 1e-9)); f++) {
				int v = 0;
				for (int c = 0; c < channels; c++) {
					int at = (f * channels + c) * 2;
					v += (short) (raw[at] & 0xFF | raw[at + 1] << 8);
				}
				sum += (Math.min(to, f + 1) - Math.max(from, f)) * v / channels;
			}
			out[i] = (short) Math.clamp(Math.round(sum / each), -32768, 32767);
		}
	}

	static double loudness(short[] pcm) {
		long sum = 0;
		for (short s : pcm) sum += (long) s * s;
		return Math.sqrt(sum / (double) pcm.length);
	}

	// ---- trying them in the settings ----

	enum Test { OFF, STARTING, LISTENING, SILENT, MISSING }

	static volatile Test test = Test.OFF;
	/** Loudness of the last moment. */
	static volatile double level;
	private static volatile int trial;

	/** Listens until {@link #stop}, only to show how loud it is: nothing is kept or sent. */
	static void listen() {
		int mine = ++trial;
		test = Test.STARTING;
		level = 0;
		thread("microphone test", () -> {
			Microphone mic = null;
			try {
				short[] pcm = new short[Voice.FRAME];
				int nothing = 0;
				while (trial == mine) {
					if (Voice.testMicrophone != null) {
						pcm = Voice.testMicrophone.get();
						Thread.sleep(20);
					} else {
						if (mic != null && !mic.name.equals(Store.settings.microphone)) {
							mic.close();
							mic = null;
							nothing = 0;
						}
						if (mic == null) mic = Microphone.open();
						if (!mic.read(pcm)) throw new LineUnavailableException("The microphone has gone away");
					}
					double now = loudness(pcm);
					nothing = now < 2 ? nothing + 1 : 0;
					level = Math.max(now, level * 0.85);
					// a microphone that works always has some noise: this one is off, kept from us by the system, or not the right one
					if (trial == mine) test = nothing > 60 ? Test.SILENT : Test.LISTENING;
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			} catch (Exception e) {
				ResurgencePhone.LOG.warn("Microphone not available", e);
				if (trial == mine) test = Test.MISSING;
			} finally {
				if (mic != null) mic.close();
			}
		});
	}

	static void stop() {
		trial++;
		test = Test.OFF;
		level = 0;
	}

	/** Three rising notes from the chosen speaker. */
	static void chime() {
		thread("speaker test", () -> {
			short[] pcm = new short[Voice.RATE * 3 / 4];
			double[] notes = {523.25, 659.25, 783.99};
			int one = pcm.length / 3;
			for (int i = 0; i < pcm.length; i++) {
				double t = i % one / (double) one;
				pcm[i] = (short) (7000 * Math.sin(i * 2 * Math.PI * notes[i / one] / Voice.RATE) * Math.min(1, t * 20) * (1 - t));
			}
			if (Voice.testSpeaker != null) {
				Voice.testSpeaker.accept(pcm);
				return;
			}
			byte[] raw = new byte[pcm.length * 2];
			for (int i = 0; i < pcm.length; i++) {
				raw[i * 2] = (byte) pcm[i];
				raw[i * 2 + 1] = (byte) (pcm[i] >> 8);
			}
			try (SourceDataLine line = speaker(Voice.FRAME * 2 * 6)) {
				line.start();
				line.write(raw, 0, raw.length);
				line.drain();
			} catch (Exception e) {
				ResurgencePhone.LOG.warn("Speaker not available", e);
				net.minecraft.client.Minecraft.getInstance().execute(() -> PhoneUi.toast(PhoneUi.tr("no_speaker")));
			}
		});
	}

	private static void thread(String name, Runnable r) {
		Thread t = new Thread(r, "Resurgence Phone " + name);
		t.setDaemon(true);
		t.start();
	}
}
