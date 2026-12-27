package dev.resurgence.phone.client;

import dev.resurgence.phone.ResurgencePhone;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Composite;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * A small immediate mode toolkit. The screen is drawn on the processor into one ordinary texture, so it does not
 * depend on the game's drawing pipeline. The game's thread only lists the shapes; another one paints them. Pictures already on the graphics card (camera, video, skins) are placed
 * behind it as quads, seen through holes in the screen.
 */
final class Ui {
	/** The canvas of a phone that stands, in units; on its side it is H wide and W high. */
	static final int W = 160, H = 320, S = 3;
	/** On its side the contents leave room for the front camera and the round corners, and are a little smaller. */
	private static final double SAFE = 14, LIE = (H - 2 * SAFE) / H;

	/** A picture behind the screen, in units of the canvas. */
	record Quad(Identifier texture, float x, float y, float w, float h, float u0, float v0, float u1, float v1) {}

	/** One of the two shapes of the screen. */
	private static final class Canvas {
		final Identifier id;
		final int w, h;
		BufferedImage back, front;
		DynamicTexture texture;
		boolean used;

		Canvas(String name, int w, int h) {
			id = ResurgencePhone.id(name);
			this.w = w;
			this.h = h;
		}
	}

	/** A drawing: what is behind it, and if it differs from the one before. */
	private record Frame(Canvas canvas, List<Quad> quads, boolean snow, boolean changed, boolean secret) {}

	private static final ExecutorService PAINTER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Resurgence Phone screen");
		t.setDaemon(true);

		return t;
	});
	/** For the tests: time spent painting, away from the game. */
	static volatile long paintNanos;

	private final Canvas standing, lying;
	private Canvas shown;
	private CompletableFuture<Frame> painting;
	private List<Consumer<Graphics2D>> strokes = new ArrayList<>();
	private PixelFont font;
	/** What takes the mouse, in units of the canvas. */
	private double clipX, clipY, clipW, clipH;

	List<Quad> quads = List.of();
	/** It snows between the pictures behind the screen and what is drawn on it. */
	boolean snow;
	private List<Quad> building = new ArrayList<>();
	private boolean snowing;
	/** What is being drawn, and what is on the glass now, is not for the eyes of others. */
	boolean hide, secret = true;
	/** How many different pictures were shown. */
	long count;
	private double rawX = -50, rawY = -50;
	/** The mouse, seen from the part that is being drawn. */
	double mouseX = -50, mouseY = -50;
	boolean click, release;
	/** The mouse button is held down. */
	boolean down;
	double wheel;

	/** The phone lies on its side. */
	boolean lie;
	/** Size for the contents, and the edges of the glass around them. */
	double w = W, h = H, left, full = W;
	/** Room to the right of the part that is being drawn. */
	double room = W;
	private double ox, oy, k = 1, at;

	Ui(String name) {
		standing = new Canvas(name, W, H);
		lying = new Canvas(name + "_wide", H, W);
	}

	void begin(boolean lie) {
		if (font == null) font = new PixelFont();
		this.lie = lie;
		w = lie ? H : W;
		h = lie ? W / LIE : H;
		left = lie ? -SAFE / LIE : 0;
		full = lie ? H / LIE : W;
		strokes = new ArrayList<>(512);
		building = new ArrayList<>();
		snowing = false;
		stroke(g -> {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
			g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		});
		unclip();
	}

	private void stroke(Consumer<Graphics2D> s) {
		strokes.add(s);
	}

	/** Gives the list to the painter. */
	void end() {
		if (painting != null) { // only the tests draw twice without a frame of the game in between
			painting.join();
			show();
		}
		base();
		Canvas c = lie ? lying : standing;
		if (c.texture == null) {
			c.back = new BufferedImage(c.w * S, c.h * S, BufferedImage.TYPE_INT_ARGB);
			c.front = new BufferedImage(c.w * S, c.h * S, BufferedImage.TYPE_INT_ARGB);
			c.texture = new Moving.Smooth(c.w * S, c.h * S);
			Minecraft.getInstance().getTextureManager().register(c.id, c.texture);
		}
		List<Consumer<Graphics2D>> all = strokes;
		List<Quad> behind = building;
		boolean snow = snowing, hidden = hide;
		painting = CompletableFuture.supplyAsync(() -> paint(c, all, behind, snow, hidden), PAINTER);
		click = release = false;
		wheel = 0;
	}

	private static Frame paint(Canvas c, List<Consumer<Graphics2D>> all, List<Quad> behind, boolean snow, boolean secret) {
		long began = System.nanoTime();
		Graphics2D g = c.back.createGraphics();
		try {
			for (Consumer<Graphics2D> s : all) s.accept(g);
		} catch (RuntimeException e) {
			ResurgencePhone.LOG.error("The screen could not be painted", e);
		} finally {
			g.dispose();
		}
		boolean changed = !c.used || !java.util.Arrays.equals(Pictures.pixels(c.back), Pictures.pixels(c.front));
		if (changed) Pictures.copy(c.back, c.texture.getPixels(), false);
		paintNanos += System.nanoTime() - began;
		return new Frame(c, behind, snow, changed, secret);
	}

	/** Every frame of the game: puts the last drawing on the glass when it is ready. */
	boolean show() {
		if (painting == null || !painting.isDone()) return false;
		Frame f = painting.join();
		painting = null;
		Canvas c = f.canvas;
		if (f.changed) {
			c.texture.upload();
			BufferedImage old = c.front;
			c.front = c.back;
			c.back = old;
			c.used = true;
		}
		if (f.changed || c != shown || !f.quads.equals(quads)) count++;
		shown = c;
		quads = f.quads;
		snow = f.snow;
		secret = f.secret;
		return true;
	}

	/** The last drawing is not finished yet. */
	boolean busy() {
		return painting != null;
	}

	/** Null before the first drawing. */
	Identifier texture() {
		return shown == null ? null : shown.id;
	}

	/** What is on the glass now was drawn for a phone on its side. */
	boolean shownWide() {
		return shown == lying;
	}

	void forgetFont() {
		font = null;
		Pictures.forgetTextures();
	}

	/** What is on the glass now. */
	BufferedImage snapshot() {
		return shown.front;
	}

	// ---- where things go on a phone that lies; nothing happens on one that stands ----

	/** The next things are drawn from this point, larger or smaller. */
	void view(double x, double y, double scale) {
		double unit = lie ? LIE : 1;
		if (!lie) {
			x = y = 0;
			scale = 1;
		}
		at = x;
		ox = (lie ? SAFE : 0) + x * unit;
		oy = y * unit;
		k = unit * scale;
		room = (w - x) / scale;
		look();
	}

	private void look() {
		mouseX = (rawX - ox) / k;
		mouseY = (rawY - oy) / k;
	}

	void base() {
		view(0, 0, 1);
	}

	void shift(double x, double y) {
		view(x, y, 1);
	}

	/** Puts what a standing phone shows between these heights in half of a lying one, under "top". */
	void fit(double y0, double y1, double x, double top) {
		double have = h - 12.5 - top, scale = Math.min(1, have / (y1 - y0));
		view(x + 80 * (1 - scale), top + (have - (y1 - y0) * scale) / 2 - y0 * scale, scale);
	}

	/** How far to the right the part that is being drawn begins. */
	double at() {
		return at;
	}

	void mouse(double x, double y) {
		rawX = x;
		rawY = y;
		look();
	}

	/** The mouse is on the glass. */
	boolean inside() {
		return rawX >= 0 && rawX < (lie ? H : W) && rawY >= 0 && rawY < (lie ? W : H);
	}

	private int x(double v) {
		return (int) Math.round((ox + v * k) * S);
	}

	private int y(double v) {
		return (int) Math.round((oy + v * k) * S);
	}

	/** A length. */
	private int px(double v) {
		return (int) Math.round(v * k * S);
	}

	// ---- shapes ----

	void rect(double x, double y, double w, double h, int argb) {
		int a = x(x), b = y(y), c = x(x + w) - a, d = y(y + h) - b; // two that touch leave no line between them
		stroke(g -> {
			g.setColor(new Color(argb, true));
			g.fillRect(a, b, c, d);
		});
	}

	/** The whole glass. */
	void fill(int argb) {
		stroke(g -> {
			g.setColor(new Color(argb, true));
			g.fillRect(0, 0, H * S, H * S);
		});
	}


	/** A flat shape: x and y of each corner. Without smooth edges, which cost most of the time here. */
	void poly(int argb, double... at) {
		int n = at.length / 2;
		int[] xs = new int[n], ys = new int[n];
		for (int i = 0; i < n; i++) {
			xs[i] = x(Math.clamp(at[i * 2], -900, 1060));
			ys[i] = y(Math.clamp(at[i * 2 + 1], -400, 720));
		}
		stroke(g -> {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
			g.setColor(new Color(argb, true));
			g.fillPolygon(xs, ys, n);
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		});
	}

	void image(BufferedImage img) {
		stroke(g -> g.drawImage(img, 0, 0, null));
	}

	/** A picture behind the whole glass, that it can snow on. */
	void behind(Identifier picture, boolean snow) {
		stroke(g -> {
			g.setComposite(AlphaComposite.Clear);
			g.fillRect(0, 0, H * S, H * S);
			g.setComposite(AlphaComposite.SrcOver);
		});
		building.add(new Quad(picture, 0, 0, lie ? H : W, lie ? W : H, 0, 0, 1, 1));
		snowing = snow;
	}

	void round(double x, double y, double w, double h, double r, int argb) {
		int a = x(x), b = y(y), c = px(w), d = px(h), e = px(r * 2);
		stroke(g -> {
			g.setColor(new Color(argb, true));
			g.fillRoundRect(a, b, c, d, e, e);
		});
	}

	void outline(double x, double y, double w, double h, double r, int argb) {
		int a = x(x), b = y(y), c = px(w), d = px(h), e = px(r * 2);
		stroke(g -> {
			g.setColor(new Color(argb, true));
			g.setStroke(new java.awt.BasicStroke(S));
			g.drawRoundRect(a, b, c, d, e, e);
		});
	}

	private record Sprite(String name, int w, int h, int extra, int argb) {}

	/** Small shapes that come back at every drawing, kept as pictures: copying is much faster than painting. Only for the painter. */
	private final java.util.Map<Sprite, BufferedImage> sprites = new java.util.LinkedHashMap<>(256, 0.75F, true) {
		@Override
		protected boolean removeEldestEntry(java.util.Map.Entry<Sprite, BufferedImage> eldest) {
			return size() > 500;
		}
	};

	/** Draws a kept shape with its centre here; the painter works around the middle of the picture. */
	private void sprite(Sprite key, double cx, double cy, Consumer<Graphics2D> painter) {
		int x = (int) Math.round((ox + cx * k) * S - key.w / 2.0), y = (int) Math.round((oy + cy * k) * S - key.h / 2.0);
		stroke(g -> {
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
			g.drawImage(img, x, y, null);
		});
	}

	void disc(double cx, double cy, double r, int argb) {
		if (r > 20) {
			var round = new java.awt.geom.Ellipse2D.Double((ox + (cx - r) * k) * S, (oy + (cy - r) * k) * S, r * 2 * k * S, r * 2 * k * S);
			stroke(g -> {
				g.setColor(new Color(argb, true));
				g.fill(round);
			});
			return;
		}
		int q = (int) Math.round(r * k * S * 8), side = 2 * (int) Math.ceil(r * k * S + 1);
		sprite(new Sprite("disc", side, side, q, argb), cx, cy, p -> {
			p.setColor(new Color(argb, true));
			p.fill(new java.awt.geom.Ellipse2D.Double(-q / 8.0, -q / 8.0, q / 4.0, q / 4.0));
		});
	}

	/** Rounded box, lighter at the top, like the icons of the apps. */
	void app(double x, double y, double w, double h, double r, int argb) {
		int pw = px(w), ph = px(h), e = px(r * 2);
		if (pw < 1 || ph < 1) return;
		sprite(new Sprite("app", pw + 2, ph + 2, e, argb), x + w / 2, y + h / 2, p -> {
			Color c = new Color(argb);
			Color top = new Color(Math.min(255, c.getRed() + 34), Math.min(255, c.getGreen() + 34), Math.min(255, c.getBlue() + 34));
			p.setPaint(new GradientPaint(0, -ph / 2F, top, 0, ph / 2F, c));
			p.fill(new java.awt.geom.RoundRectangle2D.Double(-pw / 2.0, -ph / 2.0, pw, ph, e, e));
		});
	}

	/** A picture with round corners, as the icon of an app. */
	void app(String name, BufferedImage img, double x, double y, double side, double r) {
		int p = px(side), e = px(r * 2);
		if (p < 1) return;
		sprite(new Sprite("app:" + name, p + 2, p + 2, e, 0), x + side / 2, y + side / 2, to -> {
			to.setPaint(new java.awt.TexturePaint(img, new java.awt.geom.Rectangle2D.Double(-p / 2.0, -p / 2.0, p, p)));
			to.fill(new java.awt.geom.RoundRectangle2D.Double(-p / 2.0, -p / 2.0, p, p, e, e));
		});
	}

	/** A part of a picture in a box with round corners. */
	void cut(BufferedImage img, int sx, int sy, int sw, int sh, double x, double y, double w, double h, double r) {
		double u = k * S, a = (ox + x * k) * S, b = (oy + y * k) * S;
		java.awt.geom.AffineTransform t = java.awt.geom.AffineTransform.getTranslateInstance(a - sx * w * u / sw, b - sy * h * u / sh);
		t.scale(w * u / sw, h * u / sh);
		var box = new java.awt.geom.RoundRectangle2D.Double(a, b, w * u, h * u, r * 2 * u, r * 2 * u);
		stroke(g -> {
			java.awt.Shape old = g.getClip();
			g.clip(box);
			g.drawImage(img, t, null);
			g.setClip(old);
		});
	}

	/** The coloured ring of a story that was not seen yet. */
	void glow(double cx, double cy, double r, double thick) {
		int x0 = x(cx - r), y0 = y(cy - r), x1 = x(cx + r), y1 = y(cy + r), side = px(r * 2);
		float wide = (float) (thick * k * S);
		stroke(g -> {
			g.setPaint(new GradientPaint(x0, y1, new Color(0xFFB020), x1, y0, new Color(0xD61FC0)));
			g.setStroke(new java.awt.BasicStroke(wide));
			g.drawOval(x0, y0, side, side);
		});
	}

	void ring(double cx, double cy, double r, double thick, int argb) {
		int x0 = x(cx - r), y0 = y(cy - r), side = px(r * 2);
		float wide = (float) (thick * k * S);
		stroke(g -> {
			g.setColor(new Color(argb, true));
			g.setStroke(new java.awt.BasicStroke(wide));
			g.drawOval(x0, y0, side, side);
		});
	}

	void line(double x0, double y0, double x1, double y1, double thick, int argb) {
		int a = x(x0), b = y(y0), c = x(x1), d = y(y1);
		float wide = (float) (thick * k * S);
		stroke(g -> {
			g.setColor(new Color(argb, true));
			g.setStroke(new java.awt.BasicStroke(wide, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
			g.drawLine(a, b, c, d);
		});
	}

	void gradient(double x, double y, double w, double h, int top, int bottom) {
		int a = x(x), b = y(y), c = px(w), d = px(h), e = y(y + h);
		stroke(g -> {
			g.setPaint(new GradientPaint(0, b, new Color(top, true), 0, e, new Color(bottom, true)));
			g.fillRect(a, b, c, d);
		});
	}

	void picture(BufferedImage img, double x, double y, double w, double h) {
		int x0 = x(x), y0 = y(y), x1 = x(x + w), y1 = y(y + h);
		if (img.getWidth() <= 64) { // pixel art stays sharp
			stroke(g -> {
				g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
				g.drawImage(img, x0, y0, x1 - x0, y1 - y0, null);
				g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			});
			return;
		}
		double s = Math.max(w / img.getWidth(), h / img.getHeight());
		int sw = (int) (w / s), sh = (int) (h / s), sx = (img.getWidth() - sw) / 2, sy = (img.getHeight() - sh) / 2;
		stroke(g -> g.drawImage(img, x0, y0, x1, y1, sx, sy, sx + sw, sy + sh, null));
	}

	/** Where a picture of this shape is seen whole inside a box; the box itself when both stand or both lie. */
	static double[] whole(int tw, int th, double x, double y, double w, double h) {
		if (tw > th == w > h) return new double[] {x, y, w, h};
		double s = Math.min(w / tw, h / th);
		return new double[] {x + (w - tw * s) / 2, y + (h - th * s) / 2, tw * s, th * s};
	}

	/** Size as for the letters: 9 canvas pixels for each unit. */
	void icon(String name, double cx, double cy, double size, int argb) {
		int side = 2 * (int) Math.ceil(size * k * 5.6 + 1), q = (int) Math.round(size * k * 9.6 * 4);
		sprite(new Sprite(name, side, side, q, argb), cx, cy, p -> {
			p.setColor(new Color(argb, true));
			p.fill(Icons.at(name, 0, 0, q / 4.0));
		});
	}

	/** A chess piece: filled, with a border. */
	void piece(int kind, double cx, double cy, double side, int fill, int border) {
		double u = side * k * S;
		int box = 2 * (int) Math.ceil(u / 2 + 3);
		sprite(new Sprite("piece" + kind, box, box, border, fill), cx, cy, p -> {
			java.awt.Shape s = Icons.at("piece" + kind, 0, 0, u);
			p.setColor(new Color(border, true));
			p.setStroke(new java.awt.BasicStroke(S * 0.9F, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
			p.draw(s);
			p.setColor(new Color(fill, true));
			p.fill(s);
		});
	}

	private java.awt.geom.Path2D[] outside;
	private double roundness;
	private boolean outsideLies;

	/** Paints everything outside the round corners of the glass. */
	void corners(double r, int argb) {
		if (outside == null || roundness != r || outsideLies != lie) {
			roundness = r;
			outsideLies = lie;
			outside = new java.awt.geom.Path2D[4];
			for (int i = 0; i < 4; i++) {
				double cx = i % 2 * (lie ? H : W) * S, cy = i / 2 * (lie ? W : H) * S, sx = i % 2 == 0 ? 1 : -1, sy = i / 2 == 0 ? 1 : -1, q = r * S, k = q * 0.4477;
				var p = new java.awt.geom.Path2D.Double();
				p.moveTo(cx, cy);
				p.lineTo(cx + sx * q, cy);
				p.curveTo(cx + sx * k, cy, cx, cy + sy * k, cx, cy + sy * q);
				p.closePath();
				outside[i] = p;
			}
		}
		java.awt.geom.Path2D[] all = outside;
		stroke(g -> {
			g.setColor(new Color(argb, true));
			for (var p : all) g.fill(p);
		});
	}

	/** Something at the top of a standing phone, which is at the left when it lies. The corner given is the upper left one, standing. */
	void top(double x, double y, double w, double h, double r, int argb) {
		double a = (lie ? y : x) * S, b = (lie ? W - x - w : y) * S, c = (lie ? h : w) * S, d = (lie ? w : h) * S;
		var shape = new java.awt.geom.RoundRectangle2D.Double(a, b, c, d, r * 2 * S, r * 2 * S);
		stroke(g -> {
			g.setColor(new Color(argb, true));
			g.fill(shape);
		});
	}

	// ---- text; 2 is small, 3 normal, 4 and more for titles ----

	void text(String s, double x, double y, double size, int argb) {
		text(s, x, y, size, argb, SmoothFont.get());
	}

	/** With these letters, or with the ones of the game when there are none. */
	void text(String s, double x, double y, double size, int argb, SmoothFont smooth) {
		float a = (float) ((ox + x * k) * S), b = (float) ((oy + y * k) * S);
		double real = size * k;
		PixelFont old = font;
		stroke(g -> {
			g.setColor(new Color(argb, true));
			if (smooth == null) {
				old.draw(g, s, Math.round(a), Math.round(b), Math.max(1, (int) Math.round(real)));
				return;
			}
			g.setFont(smooth.font(s, real));
			g.drawString(s, a, (float) (b + 7 * real));
		});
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
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h && rawX >= clipX && rawX < clipX + clipW && rawY >= clipY && rawY < clipY + clipH;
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
		clipX = ox + x * k;
		clipY = oy + y * k;
		clipW = w * k;
		clipH = h * k;
		int a = x(x), b = y(y), c = px(w), d = px(h);
		stroke(g -> g.setClip(a, b, c, d));
	}

	/** The whole glass again. */
	void unclip() {
		base();
		clipX = clipY = 0;
		clipW = lie ? H : W;
		clipH = lie ? W : H;
		stroke(g -> g.setClip(null));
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
		double x0 = ox + x * k, y0 = oy + y * k, wide = w * k, high = h * k, top = Math.max(y0, clipY), bottom = Math.min(y0 + high, clipY + clipH);
		if (bottom <= top) return;
		int a = (int) Math.round(x0 * S), b = (int) Math.round(top * S), c = (int) Math.round(wide * S), d = (int) Math.round((bottom - top) * S);
		stroke(g -> {
			Composite old = g.getComposite();
			g.setComposite(AlphaComposite.Clear);
			g.fillRect(a, b, c, d);
			g.setComposite(old);
		});
		float p = v0 + (v1 - v0) * (float) ((top - y0) / high), q = v0 + (v1 - v0) * (float) ((bottom - y0) / high);
		building.add(new Quad(tex, (float) x0, (float) top, (float) wide, (float) (bottom - top), u0, p, u1, q));
	}
}
