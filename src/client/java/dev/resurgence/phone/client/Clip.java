package dev.resurgence.phone.client;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/** A video made small enough to be posted: half of the pictures, as large and clear as they fit, and the sound as in the calls. */
final class Clip {
	private Clip() {}

	/**
	 * Versions before 4.5.1 do not show a video of more than 14 pieces, and versions before 4.6 none of more than 28 or of
	 * more than half a minute: only the ones that need them have more.
	 */
	static final int MAX_SECONDS = 120, PART = 390_000, FEW_PARTS = 14, MAX_PARTS = 56;
	private static final int SHORT = 30, SHORT_PARTS = 28;
	private static final int[] SIDES = {960, 800, 640, 480};
	private static final int MAGIC = 0x52504331, EVERY = 2, SOUND = Voice.FRAME / 2 + 3;

	static byte[] pack(Path video) throws IOException {
		try (Film.Tape tape = Film.Tape.open(video)) {
			int total = Math.min(tape.pictures().size(), MAX_SECONDS * Video.FPS);
			int count = (total + EVERY - 1) / EVERY;
			ByteArrayOutputStream pcm = new ByteArrayOutputStream();
			if (tape.sounds().size() >= total) for (int i = 0; i < total; i++) pcm.write(tape.read(tape.sounds().get(i)));
			byte[] raw = pcm.toByteArray();
			int packets = raw.length / 2 / Voice.FRAME;
			int parts = total <= SHORT * Video.FPS ? SHORT_PARTS : MAX_PARTS;
			long few = (long) PART * FEW_PARTS - packets * SOUND - 12, many = (long) PART * parts - packets * SOUND - 12;
			for (float[] way : ways(tape, count, few, many)) {
				ByteArrayOutputStream all = new ByteArrayOutputStream();
				DataOutputStream out = new DataOutputStream(all);
				out.writeInt(MAGIC);
				out.writeInt(count);
				out.writeInt(packets);
				for (int i = 0; i < count && all.size() <= many; i++) {
					byte[] jpeg = Pictures.toJpeg(picture(tape, i, (int) way[0]), way[1], true);
					out.writeInt(jpeg.length);
					out.write(jpeg);
				}
				if (all.size() > many) continue;
				for (int p = 0; p < packets; p++) {
					short[] one = new short[Voice.FRAME];
					for (int i = 0, at = p * Voice.FRAME * 2; i < one.length; i++, at += 2) one[i] = (short) (raw[at] & 0xFF | raw[at + 1] << 8);
					out.write(Voice.encode(one));
				}
				if (all.size() <= PART * parts) return all.toByteArray();
			}
		}
		throw new IOException("The video is too heavy");
	}

	private static BufferedImage picture(Film.Tape tape, int i, int side) throws IOException {
		return Pictures.fit(Pictures.fromJpeg(tape.read(tape.pictures().get(i * EVERY)), 2048), side, side);
	}

	/** Sizes and qualities to try, the best first, from the weight of a few pictures of the video. */
	private static List<float[]> ways(Film.Tape tape, int count, long few, long many) throws IOException {
		List<float[]> out = new ArrayList<>();
		int tries = Math.min(count, 10);
		for (long room : new long[] {few, many}) {
			for (int side : SIDES) {
				List<BufferedImage> some = new ArrayList<>();
				for (int i = 0; i < tries; i++) some.add(picture(tape, i * count / tries, side));
				for (float quality = 0.85F; quality > 0.58F; quality -= 0.09F) {
					long weight = 0;
					for (BufferedImage img : some) weight += Pictures.toJpeg(img, quality, true).length + 4;
					if (weight * count / tries * 1.06 > room) continue;
					out.add(new float[] {side, quality});
					break;
				}
				// small and heavy: better more pieces and a clear picture
				if (!out.isEmpty() || room == few && side <= 800) break;
			}
			if (!out.isEmpty()) break;
		}
		for (float quality = 0.5F; quality > 0.1F; quality -= 0.12F) out.add(new float[] {480, quality});
		return out;
	}

	/** Back to a file that {@link Film} plays. The data comes from another player. */
	static void unpack(byte[] data, Path to) throws IOException {
		Path part = to.resolveSibling(to.getFileName() + ".part");
		try {
			ByteBuffer in = ByteBuffer.wrap(data);
			if (in.getInt() != MAGIC) throw new IOException("Not a video");
			int count = in.getInt(), packets = in.getInt();
			if (count < 1 || count > MAX_SECONDS * Video.FPS || packets < 0 || packets > (MAX_SECONDS + 1) * 50) throw new IOException("Video too long");
			List<byte[]> pictures = new ArrayList<>();
			for (int i = 0; i < count; i++) {
				byte[] jpeg = new byte[Math.clamp(in.getInt(), 0, in.remaining())];
				in.get(jpeg);
				pictures.add(jpeg);
			}
			short[] pcm = new short[packets * Voice.FRAME];
			byte[] one = new byte[SOUND];
			for (int p = 0; p < packets; p++) {
				in.get(one);
				System.arraycopy(Voice.decode(one), 0, pcm, p * Voice.FRAME, Voice.FRAME);
			}
			BufferedImage first = Pictures.fromJpeg(pictures.getFirst(), 1024);
			Files.createDirectories(to.getParent());
			try (Video.Avi avi = new Video.Avi(part, first.getWidth(), first.getHeight(), packets > 0)) {
				for (int i = 0; i < count * EVERY; i++) {
					avi.picture(pictures.get(i / EVERY));
					if (packets == 0) continue;
					byte[] sound = new byte[Video.SAMPLES * 2];
					for (int k = 0, at = i * Video.SAMPLES; k < Video.SAMPLES && at < pcm.length; k++, at++) {
						sound[k * 2] = (byte) pcm[at];
						sound[k * 2 + 1] = (byte) (pcm[at] >> 8);
					}
					avi.sound(sound);
				}
			}
			Files.move(part, to, StandardCopyOption.REPLACE_EXISTING);
		} catch (RuntimeException e) {
			throw new IOException("Broken video", e);
		} finally {
			Files.deleteIfExists(part);
		}
	}
}
