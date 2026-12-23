package dev.resurgence.phone.client;

import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.util.HashMap;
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
	private final Map<Double, Font[]> sizes = new HashMap<>();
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
				ready = f;
				PhoneUi.dirty();
			} catch (Throwable e) {
				dev.resurgence.phone.ResurgencePhone.LOG.warn("No smooth fonts here, using the game's letters", e);
			}
		});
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
