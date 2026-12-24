import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.*;
import javax.imageio.ImageIO;

/** Paints the bodies of the phones: "java tools/Bodies.java" from the folder of the project. Front on the left, frame in the middle, back on the right. */
public class Bodies {
	static final int N = 512;
	static Graphics2D g;
	/** Painting the light grey one that gets its colour in the game; how bright the real back is. */
	static boolean plain;
	static double light;

	/** Panels and rings keep only how much brighter than the back they are. */
	static Color shade(Color c) {
		if (!plain) return c;
		int v = (int) Math.clamp(lum(c) / light * 205, 40, 250);
		return new Color(v, v, v);
	}

	static double lum(Color c) { return c.getRed() * 0.3 + c.getGreen() * 0.59 + c.getBlue() * 0.11; }

	static void rect(double x, double y, double w, double h, double r, Paint c) {
		g.setPaint(c instanceof Color k ? shade(k) : c);
		g.fill(new RoundRectangle2D.Double(x, y, w, h, r * 2, r * 2));
	}

	static void line(double x, double y, double w, double h, double r, Color c, double t) {
		g.setColor(shade(c));
		g.setStroke(new BasicStroke((float) t));
		g.draw(new RoundRectangle2D.Double(x, y, w, h, r * 2, r * 2));
	}

	static void disc(double x, double y, double r, Color c) {
		g.setColor(c);
		g.fill(new Ellipse2D.Double(x - r, y - r, r * 2, r * 2));
	}

	/** Units of the back: 57 wide, 110 high. */
	static void lens(double x, double y, double r, Color ring) {
		disc(x, y, r, shade(ring));
		disc(x, y, r * 0.86, new Color(0x0B0D12));
		disc(x, y, r * 0.6, new Color(0x1B2333));
		disc(x, y, r * 0.36, new Color(0x07080C));
		disc(x - r * 0.25, y - r * 0.28, r * 0.15, new Color(0x7F9BD0));
	}

	static Color c(int rgb) { return new Color(rgb); }

	static void body(String name, int frame, int back, Runnable art) throws Exception {
		light = lum(c(back));
		if (!name.isEmpty()) paint("body_" + name, frame, back, art); // the first body was painted by hand
		plain = true;
		paint(name.isEmpty() ? "body_plain" : "body_" + name + "_plain", 0xD2D2D2, 0xE4E4E4, art);
		plain = false;
	}

	static void paint(String file, int frame, int back, Runnable art) throws Exception {
		BufferedImage img = new BufferedImage(N, N, BufferedImage.TYPE_INT_ARGB);
		g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setColor(c(0x080809));
		g.fillRect(0, 0, 240, N);
		Color f = c(frame);
		g.setPaint(new GradientPaint(240, 0, f.brighter(), 272, 0, f));
		g.fillRect(240, 0, 32, N);
		g.translate(272, 0);
		g.scale(240 / 57.0, N / 110.0);
		g.clip(new Rectangle(0, 0, 57, 110));
		Color b = c(back);
		rect(0, 0, 57, 110, 0, new GradientPaint(0, 0, mix(b, Color.WHITE, 0.1), 57, 110, mix(b, Color.BLACK, 0.14)));
		art.run();
		g.dispose();
		ImageIO.write(img, "png", new File("src/main/resources/assets/resurgence_phone/textures/item/" + file + ".png"));
	}

	static Color mix(Color a, Color b, double t) {
		return new Color((int) (a.getRed() * (1 - t) + b.getRed() * t), (int) (a.getGreen() * (1 - t) + b.getGreen() * t), (int) (a.getBlue() * (1 - t) + b.getBlue() * t));
	}

	public static void main(String[] a) throws Exception {
		body("", 0x6A6E7A, 0x343844, () -> {
			rect(4, 4, 23, 21, 5, c(0x23262E));
			lens(10.5, 9.5, 4.1, c(0x9AA0AC));
			lens(21, 9.5, 4.1, c(0x9AA0AC));
			lens(10.5, 19, 4.1, c(0x9AA0AC));
			disc(21, 19, 1.7, c(0xFFF3CF));
			g.setColor(shade(c(0x7E8494)));
			g.setStroke(new BasicStroke(1.4F, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.draw(new Arc2D.Double(22.8, 47, 11.4, 11.4, 180, 180, Arc2D.OPEN));
			Path2D tip = new Path2D.Double();
			tip.moveTo(34.2, 46);
			tip.lineTo(31, 51);
			tip.lineTo(37.4, 51);
			tip.closePath();
			g.fill(tip);
		});
		body("duo", 0xC9CDD6, 0x27314F, () -> {
			rect(4, 5, 49, 17, 8.5, c(0x33406A));
			line(4, 5, 49, 17, 8.5, c(0x55659A), 0.5);
			lens(13, 13.5, 6.6, c(0xAEB6CC));
			lens(28.5, 13.5, 6.6, c(0xAEB6CC));
			disc(44, 11, 1.9, c(0xFFF3CF));
			disc(44, 17, 0.7, c(0x0B0D12));
		});
		body("fold", 0x9AA6C4, 0x2F4270, () -> {
			rect(5, 7, 15, 44, 7.5, c(0x263760));
			line(5, 7, 15, 44, 7.5, c(0x6F83B5), 0.5);
			for (int i = 0; i < 3; i++) lens(12.5, 14.6 + i * 14.4, 5.8, c(0xB9C4E0));
			disc(25, 14, 1.7, c(0xFFF3CF));
		});
		body("mini", 0x5E8BA8, 0x3A6D8C, () -> {
			rect(4, 5, 28, 28, 8, c(0x4B7F9F));
			line(4, 5, 28, 28, 8, c(0x79A9C4), 0.5);
			lens(12, 13, 6.2, c(0xB7D2E2));
			lens(24, 25, 6.2, c(0xB7D2E2));
			disc(24.5, 12, 2, c(0xFFF3CF));
			disc(12, 26, 0.7, c(0x0B0D12));
		});
		body("ultra", 0x8C84AE, 0x5B5287, () -> {
			rect(4.5, 6, 15.5, 45, 7.7, c(0x665C96));
			line(4.5, 6, 15.5, 45, 7.7, c(0x8E85BC), 0.5);
			for (int i = 0; i < 3; i++) lens(12.2, 13.8 + i * 14.7, 6, c(0x2A2740));
			lens(27, 20.5, 3.8, c(0x2A2740));
			disc(27, 11.5, 1.8, c(0xFFF3CF));
			disc(27, 29.5, 1.4, c(0x0B0D12));
		});
		body("promax", 0x7A2C3E, 0x6A2335, () -> {
			rect(2, 3.5, 53, 34, 10, c(0x742A3D));
			line(2, 3.5, 53, 34, 10, c(0x9A4559), 0.6);
			lens(12, 13, 6.8, c(0xC58A97));
			lens(12, 28.5, 6.8, c(0xC58A97));
			lens(27, 20.7, 6.8, c(0xC58A97));
			disc(46, 12, 2.2, c(0xFFF3CF));
			disc(46, 20.7, 0.7, c(0x0B0D12));
			disc(46, 29, 2, c(0x120A0D));
			rect(5, 43, 47, 60, 7, c(0x7D3347));
		});
		Path items = Path.of("src/main/resources/assets/resurgence_phone/items"), models = items.resolveSibling("models").resolve("item");
		String tint = "{ \"type\": \"minecraft:custom_model_data\", \"index\": %d, \"default\": 16777215 }", tints = ", \"tints\": [" + tint.formatted(0) + ", " + tint.formatted(1) + "]";
		for (String n : new String[] {"", "_duo", "_fold", "_mini", "_ultra", "_promax"}) for (String p : new String[] {"", "_plain"}) {
			if ((n + p).isEmpty()) continue;
			String m = n + p, t = p.isEmpty() ? "" : tints;
			Files.writeString(items.resolve("phone" + m + ".json"), "{ \"model\": { \"type\": \"minecraft:model\", \"model\": \"resurgence_phone:item/phone" + m + "\"" + t + " } }\n");
			Files.writeString(models.resolve("phone" + m + ".json"), "{ \"parent\": \"resurgence_phone:item/phone_hand\", \"textures\": { \"b\": \"resurgence_phone:item/body" + m + "\", \"particle\": \"resurgence_phone:item/body" + m + "\" } }\n");
		}
	}
}
