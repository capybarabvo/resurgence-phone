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

	/** Another number means that the screen shows something else; snow that falls counts once every so many milliseconds. */
	static long stamp(int snow) {
		long s = PhoneUi.MAIN.count * 31;
		for (Ui.Quad q : PhoneUi.MAIN.quads) {
			Moving m = Moving.of(q.texture());
			s += m != null ? m.count : q.texture().equals(Lens.TEXTURE) ? Lens.passCount : 0;
		}
		return Fx.snows(PhoneUi.MAIN, false) || Fx.snows(PhoneUi.MAIN, true) ? s + System.currentTimeMillis() / snow : s;
	}

	/** The picture comes on another thread. False when it cannot now. */
	static boolean read(int w, int h, Consumer<BufferedImage> result) {
		if (PhoneUi.MAIN.texture() == null) return false;
		boolean wide = PhoneUi.MAIN.shownWide();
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
				BufferedImage img = m != null ? m.last() : SKINS.computeIfAbsent(q.texture(), Pictures::pixels);
				if (img != null) pieces.add(new Piece(q, img));
			}
		}
		if (SKINS.size() > 60) SKINS.clear();
		boolean snow = Fx.snows(PhoneUi.MAIN, false), over = Fx.snows(PhoneUi.MAIN, true);
		if (lens) return Lens.read(1, img -> result.accept(put(pieces, img, top, w, h, wide, snow, over)));
		WORKER.execute(() -> result.accept(put(pieces, null, top, w, h, wide, snow, over)));
		return true;
	}

	/** A phone that was turned in the meantime is seen whole, with black around it. */
	private static BufferedImage put(List<Piece> pieces, BufferedImage lens, BufferedImage top, int w, int h, boolean wide, boolean snow, boolean over) {
		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		double cw = wide ? Ui.H : Ui.W, ch = wide ? Ui.W : Ui.H, k = Math.min(w / cw, h / ch), ox = (w - cw * k) / 2, oy = (h - ch * k) / 2;
		g.translate(ox, oy);
		for (Piece p : pieces) {
			BufferedImage img = p.picture == null ? lens : p.picture;
			Ui.Quad q = p.at;
			int iw = img.getWidth(), ih = img.getHeight();
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, iw <= 64 ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.drawImage(img, (int) Math.round(q.x() * k), (int) Math.round(q.y() * k), (int) Math.round((q.x() + q.w()) * k), (int) Math.round((q.y() + q.h()) * k),
					Math.round(q.u0() * iw), Math.round(q.v0() * ih), Math.round(q.u1() * iw), Math.round(q.v1() * ih), null);
		}
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		Fx.Flake flake = (x, y, size, alpha) -> {
			g.setColor(new java.awt.Color(255, 255, 255, alpha));
			g.fill(new java.awt.geom.Ellipse2D.Double((x - size) * k, (y - size) * k, size * 2 * k, size * 2 * k));
		};
		if (snow) Fx.flakes(false, cw, ch, flake);
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(top, 0, 0, (int) Math.round(cw * k), (int) Math.round(ch * k), null);
		if (over) Fx.flakes(true, cw, ch, flake);
		g.dispose();
		return out;
	}
}
