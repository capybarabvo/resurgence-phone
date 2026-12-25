package dev.resurgence.phone.client;

import com.mojang.blaze3d.platform.NativeImage;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import org.lwjgl.system.MemoryUtil;

/** Conversions between game images, Java images and JPEG data. */
final class Pictures {
	private Pictures() {}

	static {
		ImageIO.setUseCache(false);
	}

	static byte[] toJpeg(BufferedImage image, float quality) throws IOException {
		return toJpeg(image, quality, false);
	}

	/** Tight takes longer to write, for the same picture in fewer bytes. */
	static byte[] toJpeg(BufferedImage image, float quality, boolean tight) throws IOException {
		ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
		ByteArrayOutputStream out = new ByteArrayOutputStream(16_384);
		try (ImageOutputStream stream = ImageIO.createImageOutputStream(out)) {
			ImageWriteParam param = writer.getDefaultWriteParam();
			param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			param.setCompressionQuality(quality);
			if (tight) param.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
			writer.setOutput(stream);
			writer.write(null, new IIOImage(image, null, null), param);
		} finally {
			writer.dispose();
		}
		return out.toByteArray();
	}

	/** Decodes a JPEG, checking its size first: the data may come from another player. */
	static BufferedImage fromJpeg(byte[] data, int maxSide) throws IOException {
		Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("jpeg");
		ImageReader reader = readers.next();
		try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
			reader.setInput(in, true, true);
			int w = reader.getWidth(0), h = reader.getHeight(0);
			if (w < 1 || h < 1 || w > maxSide || h > maxSide) throw new IOException("Picture size not allowed: " + w + "x" + h);
			BufferedImage raw = reader.read(0);
			BufferedImage rgb = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
			Graphics2D g = rgb.createGraphics();
			g.drawImage(raw, 0, 0, null);
			g.dispose();
			return rgb;
		} catch (RuntimeException e) {
			throw new IOException("Broken picture", e);
		} finally {
			reader.dispose();
		}
	}

	private static final java.util.Map<String, BufferedImage> TEXTURES = new java.util.HashMap<>();

	/** First frame of a texture of the game, from the active resource packs; null when there is none. */
	static BufferedImage texture(String name) {
		return texture(name, net.minecraft.resources.Identifier.withDefaultNamespace("textures/" + name + ".png"));
	}

	/** A picture that comes with the mod. */
	static BufferedImage own(String name) {
		return texture("own:" + name, net.minecraft.resources.Identifier.fromNamespaceAndPath("resurgence_phone", "textures/" + name + ".png"));
	}

	private static BufferedImage texture(String name, net.minecraft.resources.Identifier id) {
		if (TEXTURES.containsKey(name)) return TEXTURES.get(name);
		BufferedImage out = null;
		try (var in = net.minecraft.client.Minecraft.getInstance().getResourceManager().open(id); NativeImage img = NativeImage.read(in)) {
			int side = img.getWidth(), high = Math.min(side, img.getHeight());
			out = new BufferedImage(side, high, BufferedImage.TYPE_INT_ARGB);
			for (int y = 0; y < high; y++) for (int x = 0; x < side; x++) out.setRGB(x, y, img.getPixel(x, y));
		} catch (IOException e) {
			dev.resurgence.phone.ResurgencePhone.LOG.debug("No texture {}", name);
		}
		TEXTURES.put(name, out);
		return out;
	}

	/** The back of a player, cut from the skin, with the outer layer already on. */
	record Behind(int arm, BufferedImage head, BufferedImage top, BufferedImage body, BufferedImage leftArm, BufferedImage rightArm, BufferedImage leftLeg, BufferedImage rightLeg) {}

	private static net.minecraft.world.entity.player.PlayerSkin seen;
	private static Behind behind;

	static Behind behind(net.minecraft.world.entity.player.PlayerSkin skin) {
		if (skin.equals(seen)) return behind;
		BufferedImage all = pixels(skin.body().texturePath());
		boolean slim = skin.model() == net.minecraft.world.entity.player.PlayerModelType.SLIM;
		if (all == null) { // a texture that cannot be read back
			all = pixels(net.minecraft.client.resources.DefaultPlayerSkin.getDefaultSkin().body().texturePath());
			slim = net.minecraft.client.resources.DefaultPlayerSkin.getDefaultSkin().model() == net.minecraft.world.entity.player.PlayerModelType.SLIM;
		}
		if (all == null) all = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
		int w = slim ? 3 : 4;
		behind = new Behind(w, part(all, 24, 8, 56, 8, 8, 8, 1), part(all, 8, 0, 40, 0, 8, 8, 1), part(all, 32, 20, 32, 36, 8, 12, 1),
				part(all, 40 + w, 52, 56 + w, 52, w, 12, 0.88), part(all, 48 + w, 20, 48 + w, 36, w, 12, 0.88),
				part(all, 28, 52, 12, 52, 4, 12, 1), part(all, 12, 20, 12, 36, 4, 12, 0.88));
		seen = skin;
		return behind;
	}

	private static BufferedImage part(BufferedImage skin, int u, int v, int u2, int v2, int w, int h, double light) {
		int k = Math.max(1, skin.getWidth() / 64);
		BufferedImage out = new BufferedImage(w * k, h * k, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < h * k; y++) for (int x = 0; x < w * k; x++) {
			int c = skin.getRGB(u * k + x, v * k + y) | 0xFF000000, over = skin.getRGB(u2 * k + x, v2 * k + y), a = over >>> 24, rgb = 0xFF;
			for (int s = 16; s >= 0; s -= 8) rgb = rgb << 8 | (int) (((over >> s & 0xFF) * a + (c >> s & 0xFF) * (255 - a)) / 255 * light);
			out.setRGB(x, y, rgb);
		}
		return out;
	}

	/** A skin in memory: downloaded ones are kept by the game, the standard ones are in its files. */
	static BufferedImage pixels(net.minecraft.resources.Identifier id) {
		var mc = net.minecraft.client.Minecraft.getInstance();
		try {
			if (mc.getTextureManager().getTexture(id) instanceof net.minecraft.client.renderer.texture.DynamicTexture t && t.getPixels() != null) return square(t.getPixels());
			try (var in = mc.getResourceManager().open(id); NativeImage img = NativeImage.read(in)) {
				return square(img);
			}
		} catch (IOException | RuntimeException e) {
			dev.resurgence.phone.ResurgencePhone.LOG.debug("No skin {}", id, e);
			return null;
		}
	}

	private static BufferedImage square(NativeImage img) throws IOException {
		int side = img.getWidth();
		if (side < 64 || img.getHeight() != side) throw new IOException("Not a skin: " + side + "x" + img.getHeight());
		BufferedImage out = new BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < side; y++) for (int x = 0; x < side; x++) out.setRGB(x, y, img.getPixel(x, y));
		return out;
	}

	static void forgetTextures() {
		TEXTURES.clear();
		seen = null;
	}

	static BufferedImage fromNative(NativeImage image) {
		int w = image.getWidth(), h = image.getHeight();
		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		int[] px = ((DataBufferInt) out.getRaster().getDataBuffer()).getData();
		long ptr = image.getPointer();
		for (int i = 0; i < px.length; i++) {
			int c = MemoryUtil.memGetInt(ptr + i * 4L);
			px[i] = (c & 0xFF) << 16 | c & 0xFF00 | c >> 16 & 0xFF;
		}
		return out;
	}

	/** Pixels as the graphics card gives them: red first, the lowest row first. */
	static BufferedImage fromCard(int[] from, int w, int h, int shrink) {
		int tw = w / shrink, th = h / shrink, n = shrink * shrink;
		BufferedImage out = new BufferedImage(tw, th, BufferedImage.TYPE_INT_RGB);
		int[] px = ((DataBufferInt) out.getRaster().getDataBuffer()).getData();
		for (int y = 0; y < th; y++) {
			for (int x = 0; x < tw; x++) {
				int r = 0, g = 0, b = 0;
				for (int j = 0; j < shrink; j++) {
					int at = (h - 1 - y * shrink - j) * w + x * shrink;
					for (int i = 0; i < shrink; i++) {
						int c = from[at + i];
						r += c & 0xFF;
						g += c >> 8 & 0xFF;
						b += c >> 16 & 0xFF;
					}
				}
				px[y * tw + x] = r / n << 16 | g / n << 8 | b / n;
			}
		}
		return out;
	}

	/** Copies ARGB pixels into a game image of the same size. */
	/** The memory of a picture with one number for each pixel. */
	static int[] pixels(BufferedImage image) {
		return ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
	}

	static void copy(BufferedImage from, NativeImage to, boolean opaque) {
		int[] px = pixels(from);
		long ptr = to.getPointer();
		int alpha = opaque ? 0xFF000000 : 0;
		for (int i = 0; i < px.length; i++) {
			int c = px[i] | alpha;
			MemoryUtil.memPutInt(ptr + i * 4L, c & 0xFF00FF00 | (c & 0xFF) << 16 | c >> 16 & 0xFF);
		}
	}

	static BufferedImage fit(BufferedImage image, int maxW, int maxH) {
		double s = Math.min(1, Math.min(maxW / (double) image.getWidth(), maxH / (double) image.getHeight()));
		int w = Math.max(1, (int) Math.round(image.getWidth() * s)), h = Math.max(1, (int) Math.round(image.getHeight() * s));
		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(image, 0, 0, w, h, null);
		g.dispose();
		return out;
	}
}
