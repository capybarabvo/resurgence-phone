package dev.resurgence.phone.client;

import java.awt.Font;
import java.awt.font.FontRenderContext;

import java.util.LinkedHashMap;
import java.util.Map;

/** The clean letters of a modern phone, from the fonts of this computer. Prepared in the background: the first use is slow. */
final class SmoothFont {
	private static final String[] WANTED = {"Segoe UI", "SF Pro Text", "Helvetica Neue", "Roboto", "Inter", "Noto Sans", "DejaVu Sans"};
	private static final FontRenderContext CONTEXT = new FontRenderContext(null, true, true);
	private static volatile SmoothFont ready;

	private final Font plain, any;
	/** Points for one unit of the old pixel letters, so that capitals are as high as before. */
	private final double scale, anyScale;
	/** Also used by the thread that paints. */
	private final Map<Double, Font[]> sizes = new java.util.concurrent.ConcurrentHashMap<>();
	private final Map<String, Double> widths = new LinkedHashMap<>(256, 0.75F, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Double> eldest) {
			return size() > 1500;
		}
	};

	private SmoothFont(Font plain, Font any) {
		this.plain = plain;
		this.any = any;
		scale = 7 * 100 / plain.deriveFont(100F).createGlyphVector(CONTEXT, "H").getVisualBounds().getHeight();
		anyScale = 7 * 100 / any.deriveFont(100F).createGlyphVector(CONTEXT, "H").getVisualBounds().getHeight();
	}

	/** Null until ready, or for ever where Java has no fonts; the game's own letters are used then. */
	static SmoothFont get() {
		return ready;
	}

	static void prepare() {
		Store.IO.execute(() -> {
			try {
				Font any = new Font(Font.SANS_SERIF, Font.PLAIN, 20), found = any;
				for (String name : WANTED) {
					Font f = new Font(name, Font.PLAIN, 20);
					if (f.getFamily().equalsIgnoreCase(name)) {
						found = f;
						break;
					}
				}
				SmoothFont f = new SmoothFont(found, any);
				if (!(f.scale > 1 && f.scale < 30)) return;
				f.warm();
				ready = f;
				PhoneUi.dirty();
			} catch (Throwable e) {
				dev.resurgence.phone.ResurgencePhone.LOG.warn("No smooth fonts here, using the game's letters", e);
			}
		});
	}

	/** The first letters and shapes take Java more than a second: not when the phone is in front of the eyes. */
	private void warm() {
		java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(480, 960, java.awt.image.BufferedImage.TYPE_INT_ARGB);
		java.awt.Graphics2D g = img.createGraphics();
		g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g.setRenderingHint(java.awt.RenderingHints.KEY_FRACTIONALMETRICS, java.awt.RenderingHints.VALUE_FRACTIONALMETRICS_ON);
		for (double size : new double[] {1.7, 1.9, 2, 2.2, 2.6, 4, 14}) {
			String s = "0123456789: ABCDEFGHILMNOPRSTUVZ abcdefghilmnopqrstuvz";
			g.setFont(font(s, size));
			g.drawString(s, 0, 200);
			g.fill(new java.awt.geom.RoundRectangle2D.Double(10, 10, 100 * size, 40, 20, 20));
		}
		g.dispose();
	}

	Font font(String s, double size) {
		Font[] f = sizes.computeIfAbsent(size, z -> new Font[] {plain.deriveFont((float) (z * scale)), any.deriveFont((float) (z * anyScale))});
		return f[plain.canDisplayUpTo(s) < 0 ? 0 : 1];
	}

	/** Canvas pixels. */
	double width(String s, double size) {
		return widths.computeIfAbsent(size + s, k -> font(s, size).getStringBounds(s, CONTEXT).getWidth());
	}
}
