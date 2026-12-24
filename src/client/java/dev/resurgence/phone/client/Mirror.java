package dev.resurgence.phone.client;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import net.minecraft.resources.Identifier;

/** The screen of the phone as one picture, for the recording of the screen and to show it to a friend. Main thread only. */
final class Mirror {
	private Mirror() {}

	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Resurgence Phone mirror");
		t.setDaemon(true);
		return t;
	});
	private static final Map<Identifier, BufferedImage> SKINS = new HashMap<>();

	private record Piece(Ui.Quad at, BufferedImage picture) {}

	/** Another number means that the screen shows something else. */
	static long stamp() {
		long s = PhoneUi.draws * 31;
		for (Ui.Quad q : PhoneUi.MAIN.quads) {
			Moving m = Moving.of(q.texture());
			s += m != null ? m.count : q.texture().equals(Lens.TEXTURE) ? Lens.passCount : 0;
		}
		return s;
	}

	/** The picture comes on another thread. False when it cannot now. */
	static boolean read(int w, int h, Consumer<BufferedImage> result) {
		if (PhoneUi.draws == 0) return false;
		BufferedImage now = PhoneUi.MAIN.snapshot(), top = new BufferedImage(now.getWidth(), now.getHeight(), BufferedImage.TYPE_INT_ARGB);
		int[] from = ((DataBufferInt) now.getRaster().getDataBuffer()).getData();
		System.arraycopy(from, 0, ((DataBufferInt) top.getRaster().getDataBuffer()).getData(), 0, from.length);
		List<Piece> pieces = new ArrayList<>();
		boolean lens = false;
		for (Ui.Quad q : PhoneUi.MAIN.quads) {
			Moving m = Moving.of(q.texture());
			if (q.texture().equals(Lens.TEXTURE)) {
				lens = true;
				// the picture of the camera is upside down on the card, but not when it is read back
				pieces.add(new Piece(new Ui.Quad(q.texture(), q.x(), q.y(), q.w(), q.h(), q.u0(), 1 - q.v0(), q.u1(), 1 - q.v1()), null));
			} else {
				BufferedImage img = m != null ? m.last : SKINS.computeIfAbsent(q.texture(), Pictures::pixels);
				if (img != null) pieces.add(new Piece(q, img));
			}
		}
		if (SKINS.size() > 60) SKINS.clear();
		if (lens) return Lens.read(1, img -> result.accept(put(pieces, img, top, w, h)));
		WORKER.execute(() -> result.accept(put(pieces, null, top, w, h)));
		return true;
	}

	private static BufferedImage put(List<Piece> pieces, BufferedImage lens, BufferedImage top, int w, int h) {
		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		double kx = w / (double) Ui.W, ky = h / (double) Ui.H;
		for (Piece p : pieces) {
			BufferedImage img = p.picture == null ? lens : p.picture;
			Ui.Quad q = p.at;
			int iw = img.getWidth(), ih = img.getHeight();
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, iw <= 64 ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.drawImage(img, (int) Math.round(q.x() * kx), (int) Math.round(q.y() * ky), (int) Math.round((q.x() + q.w()) * kx), (int) Math.round((q.y() + q.h()) * ky),
					Math.round(q.u0() * iw), Math.round(q.v0() * ih), Math.round(q.u1() * iw), Math.round(q.v1() * ih), null);
		}
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(top, 0, 0, w, h, null);
		g.dispose();
		return out;
	}
}
