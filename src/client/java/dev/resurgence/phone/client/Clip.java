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

/** A video made small enough to be posted: half of the pictures, smaller, and the sound as in the calls. */
final class Clip {
	private Clip() {}

	static final int MAX_SECONDS = 30, PART = 390_000, MAX_PARTS = 14;
	private static final int MAGIC = 0x52504331, EVERY = 2, SOUND = Voice.FRAME / 2 + 3;

	static byte[] pack(Path video) throws IOException {
		try (Film.Tape tape = Film.Tape.open(video)) {
			int total = Math.min(tape.pictures().size(), MAX_SECONDS * Video.FPS);
			List<BufferedImage> small = new ArrayList<>();
			for (int i = 0; i < total; i += EVERY) small.add(Pictures.fit(Pictures.fromJpeg(tape.read(tape.pictures().get(i)), 2048), 360, 512));
			ByteArrayOutputStream pcm = new ByteArrayOutputStream();
			if (tape.sounds().size() >= total) for (int i = 0; i < total; i++) pcm.write(tape.read(tape.sounds().get(i)));
			byte[] raw = pcm.toByteArray();
			int packets = raw.length / 2 / Voice.FRAME;
			for (float quality = 0.6F; quality > 0.1F; quality -= 0.12F) {
				ByteArrayOutputStream all = new ByteArrayOutputStream();
				DataOutputStream out = new DataOutputStream(all);
				out.writeInt(MAGIC);
				out.writeInt(small.size());
				out.writeInt(packets);
				for (BufferedImage img : small) {
					byte[] jpeg = Pictures.toJpeg(img, quality);
					out.writeInt(jpeg.length);
					out.write(jpeg);
				}
				for (int p = 0; p < packets; p++) {
					short[] one = new short[Voice.FRAME];
					for (int i = 0, at = p * Voice.FRAME * 2; i < one.length; i++, at += 2) one[i] = (short) (raw[at] & 0xFF | raw[at + 1] << 8);
					out.write(Voice.encode(one));
				}
				if (all.size() <= PART * MAX_PARTS) return all.toByteArray();
			}
		}
		throw new IOException("The video is too heavy");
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
