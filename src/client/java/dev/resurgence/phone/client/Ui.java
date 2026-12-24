package dev.resurgence.phone.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.resurgence.phone.ResurgencePhone;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Composite;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * A small immediate mode toolkit. The screen is drawn on the processor into one ordinary texture, so it does not
 * depend on the game's drawing pipeline. Pictures already on the graphics card (camera, video, skins) are placed
 * behind it as quads, seen through holes in the screen.
 */
final class Ui {
	static final int W = 160, H = 320, S = 3;
	final Identifier id;

	Ui(String name) {
		id = ResurgencePhone.id(name);
	}

	/** A picture behind the screen, in screen units. */
	record Quad(Identifier texture, float x, float y, float w, float h, float u0, float v0, float u1, float v1) {}

	private final BufferedImage image = new BufferedImage(W * S, H * S, BufferedImage.TYPE_INT_ARGB);
	private Graphics2D g;
	private PixelFont font;
	private DynamicTexture texture;
	private Rectangle clip = new Rectangle(0, 0, W, H);

	List<Quad> quads = List.of();
	private List<Quad> building = new ArrayList<>();
	double mouseX = -1, mouseY = -1;
	boolean click, release;
	/** The mouse button is held down. */
	boolean down;
	double wheel;

	void begin() {
		if (font == null) font = new PixelFont();
		g = image.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		building = new ArrayList<>();
		unclip();
	}

	void end() {
		g.dispose();
		quads = building;
		if (texture == null) {
			texture = new Glass();
			Minecraft.getInstance().getTextureManager().register(id, texture);
		}
		Pictures.copy(image, texture.getPixels(), false);
		texture.upload();
		click = release = false;
		wheel = 0;
	}

	void forgetFont() {
		font = null;
		Pictures.forgetTextures();
	}

	BufferedImage snapshot() {
		return image;
	}

	// ---- shapes ----

	void rect(double x, double y, double w, double h, int argb) {
		g.setColor(new Color(argb, true));
		g.fillRect(px(x), px(y), px(w), px(h));
	}

	/** Letters are drawn larger than they are seen: read between the pixels, not the nearest one. */
	private static final class Glass extends DynamicTexture {
		Glass() {
			super(() -> "Resurgence Phone screen", new NativeImage(W * S, H * S, false));
			sampler = com.mojang.blaze3d.systems.RenderSystem.getSamplerCache().getClampToEdge(com.mojang.blaze3d.textures.FilterMode.LINEAR);
		}
	}

	/** A flat shape: x and y of each corner. Without smooth edges, which cost most of the time here. */
	void poly(int argb, double... at) {
		int n = at.length / 2;
		int[] xs = new int[n], ys = new int[n];
		for (int i = 0; i < n; i++) {
			xs[i] = (int) Math.round(Math.clamp(at[i * 2], -400, 560) * S);
			ys[i] = (int) Math.round(Math.clamp(at[i * 2 + 1], -400, 720) * S);
		}
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
		g.setColor(new Color(argb, true));
		g.fillPolygon(xs, ys, n);
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
	}

	void image(BufferedImage img) {
		g.drawImage(img, 0, 0, null);
	}

	void round(double x, double y, double w, double h, double r, int argb) {
		g.setColor(new Color(argb, true));
		g.fillRoundRect(px(x), px(y), px(w), px(h), px(r * 2), px(r * 2));
	}

	void outline(double x, double y, double w, double h, double r, int argb) {
		g.setColor(new Color(argb, true));
		g.setStroke(new java.awt.BasicStroke(S));
		g.drawRoundRect(px(x), px(y), px(w), px(h), px(r * 2), px(r * 2));
	}

	private record Sprite(String name, int w, int h, int extra, int argb) {}

	/** Small shapes that come back at every drawing, kept as pictures: copying is much faster than painting. */
	private final java.util.Map<Sprite, BufferedImage> sprites = new java.util.LinkedHashMap<>(256, 0.75F, true) {
		@Override
		protected boolean removeEldestEntry(java.util.Map.Entry<Sprite, BufferedImage> eldest) {
			return size() > 500;
		}
	};

	/** Draws a kept shape with its centre here; the painter works around the middle of the picture. */
	private void sprite(Sprite key, double cx, double cy, java.util.function.Consumer<Graphics2D> painter) {
		BufferedImage img = sprites.get(key);
		if (img == null) {
			img = new BufferedImage(key.w, key.h, BufferedImage.TYPE_INT_ARGB_PRE);
			Graphics2D p = img.createGraphics();
			p.setRenderingHints(g.getRenderingHints());
			p.translate(key.w / 2.0, key.h / 2.0);
			painter.accept(p);
			p.dispose();
			sprites.put(key, img);
		}
		g.drawImage(img, (int) Math.round(cx * S - key.w / 2.0), (int) Math.round(cy * S - key.h / 2.0), null);
	}

	void disc(double cx, double cy, double r, int argb) {
		if (r > 20) {
			g.setColor(new Color(argb, true));
			g.fill(new java.awt.geom.Ellipse2D.Double((cx - r) * S, (cy - r) * S, r * 2 * S, r * 2 * S));
			return;
		}
		int q = (int) Math.round(r * S * 8), side = 2 * (int) Math.ceil(r * S + 1);
		sprite(new Sprite("disc", side, side, q, argb), cx, cy, p -> {
			p.setColor(new Color(argb, true));
			p.fill(new java.awt.geom.Ellipse2D.Double(-q / 8.0, -q / 8.0, q / 4.0, q / 4.0));
		});
	}

	/** Rounded box, lighter at the top, like the icons of the apps. */
	void app(double x, double y, double w, double h, double r, int argb) {
		int pw = px(w), ph = px(h);
		if (pw < 1 || ph < 1) return;
		sprite(new Sprite("app", pw + 2, ph + 2, px(r * 2), argb), x + w / 2, y + h / 2, p -> {
			Color c = new Color(argb);
			Color top = new Color(Math.min(255, c.getRed() + 34), Math.min(255, c.getGreen() + 34), Math.min(255, c.getBlue() + 34));
			p.setPaint(new GradientPaint(0, -ph / 2F, top, 0, ph / 2F, c));
			p.fill(new java.awt.geom.RoundRectangle2D.Double(-pw / 2.0, -ph / 2.0, pw, ph, px(r * 2), px(r * 2)));
		});
	}

	/** A picture with round corners, as the icon of an app. */
	void app(String name, BufferedImage img, double x, double y, double side, double r) {
		int p = px(side);
		if (p < 1) return;
		sprite(new Sprite("app:" + name, p + 2, p + 2, px(r * 2), 0), x + side / 2, y + side / 2, to -> {
			to.setPaint(new java.awt.TexturePaint(img, new java.awt.geom.Rectangle2D.Double(-p / 2.0, -p / 2.0, p, p)));
			to.fill(new java.awt.geom.RoundRectangle2D.Double(-p / 2.0, -p / 2.0, p, p, px(r * 2), px(r * 2)));
		});
	}

	/** A part of a picture in a box with round corners. */
	void cut(BufferedImage img, int sx, int sy, int sw, int sh, double x, double y, double w, double h, double r) {
		java.awt.geom.AffineTransform t = java.awt.geom.AffineTransform.getTranslateInstance(x * S - sx * w * S / sw, y * S - sy * h * S / sh);
		t.scale(w * S / sw, h * S / sh);
		java.awt.Shape old = g.getClip();
		g.clip(new java.awt.geom.RoundRectangle2D.Double(x * S, y * S, w * S, h * S, r * 2 * S, r * 2 * S));
		g.drawImage(img, t, null);
		g.setClip(old);
	}

	/** The coloured ring of a story that was not seen yet. */
	void glow(double cx, double cy, double r, double thick) {
		g.setPaint(new GradientPaint(px(cx - r), px(cy + r), new Color(0xFFB020), px(cx + r), px(cy - r), new Color(0xD61FC0)));
		g.setStroke(new java.awt.BasicStroke((float) (thick * S)));
		g.drawOval(px(cx - r), px(cy - r), px(r * 2), px(r * 2));
	}

	void ring(double cx, double cy, double r, double thick, int argb) {
		g.setColor(new Color(argb, true));
		g.setStroke(new java.awt.BasicStroke((float) (thick * S)));
		g.drawOval(px(cx - r), px(cy - r), px(r * 2), px(r * 2));
	}

	void line(double x0, double y0, double x1, double y1, double thick, int argb) {
		g.setColor(new Color(argb, true));
		g.setStroke(new java.awt.BasicStroke((float) (thick * S), java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
		g.drawLine(px(x0), px(y0), px(x1), px(y1));
	}

	void gradient(double x, double y, double w, double h, int top, int bottom) {
		g.setPaint(new GradientPaint(0, px(y), new Color(top, true), 0, px(y + h), new Color(bottom, true)));
		g.fillRect(px(x), px(y), px(w), px(h));
	}

	void hole(double x, double y, double w, double h) {
		Composite old = g.getComposite();
		g.setComposite(AlphaComposite.Clear);
		g.fillRect(px(x), px(y), px(w), px(h));
		g.setComposite(old);
	}

	void picture(BufferedImage img, double x, double y, double w, double h) {
		if (img.getWidth() <= 64) { // pixel art stays sharp
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
			g.drawImage(img, px(x), px(y), px(x + w) - px(x), px(y + h) - px(y), null);
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			return;
		}
		double s = Math.max(w / img.getWidth(), h / img.getHeight());
		int sw = (int) (w / s), sh = (int) (h / s), sx = (img.getWidth() - sw) / 2, sy = (img.getHeight() - sh) / 2;
		g.drawImage(img, px(x), px(y), px(x + w), px(y + h), sx, sy, sx + sw, sy + sh, null);
	}

	/** Size as for the letters: 9 canvas pixels for each unit. */
	void icon(String name, double cx, double cy, double size, int argb) {
		int side = 2 * (int) Math.ceil(size * 5.6 + 1), q = (int) Math.round(size * 9.6 * 4);
		sprite(new Sprite(name, side, side, q, argb), cx, cy, p -> {
			p.setColor(new Color(argb, true));
			p.fill(Icons.at(name, 0, 0, q / 4.0));
		});
	}

	/** A chess piece: filled, with a border. */
	void piece(int kind, double cx, double cy, double side, int fill, int border) {
		int box = 2 * (int) Math.ceil(side * S / 2 + 3);
		sprite(new Sprite("piece" + kind, box, box, border, fill), cx, cy, p -> {
			java.awt.Shape s = Icons.at("piece" + kind, 0, 0, side * S);
			p.setColor(new Color(border, true));
			p.setStroke(new java.awt.BasicStroke(S * 0.9F, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
			p.draw(s);
			p.setColor(new Color(fill, true));
			p.fill(s);
		});
	}

	private java.awt.geom.Path2D[] outside;
	private double roundness;

	/** Paints everything outside the round corners of the glass. */
	void corners(double r, int argb) {
		if (outside == null || roundness != r) {
			roundness = r;
			outside = new java.awt.geom.Path2D[4];
			for (int i = 0; i < 4; i++) {
				double cx = i % 2 * W * S, cy = i / 2 * H * S, sx = i % 2 == 0 ? 1 : -1, sy = i / 2 == 0 ? 1 : -1, q = r * S, k = q * 0.4477;
				var p = new java.awt.geom.Path2D.Double();
				p.moveTo(cx, cy);
				p.lineTo(cx + sx * q, cy);
				p.curveTo(cx + sx * k, cy, cx, cy + sy * k, cx, cy + sy * q);
				p.closePath();
				outside[i] = p;
			}
		}
		g.setColor(new Color(argb, true));
		for (var p : outside) g.fill(p);
	}

	// ---- text; 2 is small, 3 normal, 4 and more for titles ----

	void text(String s, double x, double y, double size, int argb) {
		g.setColor(new Color(argb, true));
		SmoothFont smooth = SmoothFont.get();
		if (smooth == null) {
			font.draw(g, s, px(x), px(y), Math.max(1, (int) Math.round(size)));
			return;
		}
		g.setFont(smooth.font(s, size));
		g.drawString(s, (float) (x * S), (float) (y * S + 7 * size));
	}

	void center(String s, double cx, double y, double size, int argb) {
		text(s, cx - width(s, size) / 2, y, size, argb);
	}

	void right(String s, double x, double y, double size, int argb) {
		text(s, x - width(s, size), y, size, argb);
	}

	double width(String s, double size) {
		SmoothFont smooth = SmoothFont.get();
		return smooth == null ? font.width(s) * Math.max(1, Math.round(size)) / (double) S : smooth.width(s, size) / S;
	}

	String trim(String s, double w, double size) {
		if (width(s, size) <= w) return s;
		while (!s.isEmpty() && width(s + "...", size) > w) s = s.substring(0, s.offsetByCodePoints(s.length(), -1));
		return s + "...";
	}

	List<String> wrap(String s, double w, double size) {
		List<String> out = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : s.split(" ")) {
			while (width(word, size) > w) { // very long word: cut it
				int n = word.length();
				while (n > 1 && width(word.substring(0, n), size) > w) n--;
				if (!line.isEmpty()) out.add(line.toString());
				line.setLength(0);
				out.add(word.substring(0, n));
				word = word.substring(n);
			}
			if (!line.isEmpty() && width(line + " " + word, size) > w) {
				out.add(line.toString());
				line.setLength(0);
			}
			if (!line.isEmpty()) line.append(' ');
			line.append(word);
		}
		if (!line.isEmpty() || out.isEmpty()) out.add(line.toString());
		return out;
	}

	// ---- input ----

	boolean hover(double x, double y, double w, double h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h && clip.contains(mouseX, mouseY);
	}

	boolean clicked(double x, double y, double w, double h) {
		if (!click || !hover(x, y, w, h)) return false;
		click = false;
		return true;
	}

	/** Round button with an icon. */
	boolean roundButton(String icon, double cx, double cy, double r, int back, int fore) {
		boolean over = hover(cx - r, cy - r, r * 2, r * 2);
		disc(cx, cy, over ? r + 1 : r, back);
		icon(icon, cx, cy, r * 0.36, fore);
		return clicked(cx - r, cy - r, r * 2, r * 2);
	}

	void clip(double x, double y, double w, double h) {
		clip = new Rectangle((int) x, (int) y, (int) w, (int) h);
		g.setClip(px(x), px(y), px(w), px(h));
	}

	void unclip() {
		clip = new Rectangle(0, 0, W, H);
		g.setClip(null);
	}

	// ---- pictures on the graphics card ----

	/** Shows a texture through a hole, cropped to fill the area. Flip v for textures drawn by the game. */
	void live(Identifier tex, int tw, int th, boolean flipV, boolean mirror, double x, double y, double w, double h) {
		double s = Math.max(w / tw, h / th);
		double cu = w / s / tw / 2, cv = h / s / th / 2;
		float u0 = (float) (0.5 - cu), u1 = (float) (0.5 + cu), v0 = (float) (0.5 - cv), v1 = (float) (0.5 + cv);
		if (flipV) {
			float t = v0;
			v0 = v1;
			v1 = t;
		}
		if (mirror) {
			float t = u0;
			u0 = u1;
			u1 = t;
		}
		quad(tex, x, y, w, h, u0, v0, u1, v1);
	}

	void quad(Identifier tex, double x, double y, double w, double h, float u0, float v0, float u1, float v1) {
		double top = Math.max(y, clip.y), bottom = Math.min(y + h, clip.y + clip.height);
		if (bottom <= top) return;
		hole(x, top, w, bottom - top);
		float a = v0 + (v1 - v0) * (float) ((top - y) / h), b = v0 + (v1 - v0) * (float) ((bottom - y) / h);
		building.add(new Quad(tex, (float) x, (float) top, (float) w, (float) (bottom - top), u0, a, u1, b));
	}

	private static int px(double v) {
		return (int) Math.round(v * S);
	}
}
