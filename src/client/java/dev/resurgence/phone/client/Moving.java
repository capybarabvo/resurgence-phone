package dev.resurgence.phone.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.resurgence.phone.ResurgencePhone;
import java.awt.image.BufferedImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/** A texture that shows one picture after the other: the video of a call or a film from the album. Main thread only. */
final class Moving {
	final Identifier id;
	/** Size of the picture; 0 before the first one. */
	int w, h;
	private DynamicTexture texture;
	private static final java.util.Map<Identifier, Moving> ALL = new java.util.HashMap<>();
	private BufferedImage last;
	/** How many pictures there were. */
	long count;
	private final boolean opaque;

	Moving(String name) {
		this(name, true);
	}

	Moving(String name, boolean opaque) {
		this.opaque = opaque;
		id = ResurgencePhone.id(name);
		ALL.put(id, this);
	}

	/** Null for a texture that is something else. */
	static Moving of(Identifier id) {
		return ALL.get(id);
	}

	/** The picture that is shown. */
	BufferedImage last() {
		if (last == null && texture != null) last = Pictures.fromNative(texture.getPixels());
		return last;
	}

	void show(BufferedImage img) {
		room(img.getWidth(), img.getHeight());
		Pictures.copy(img, texture.getPixels(), opaque);
		texture.upload();
		last = img;
	}

	/** Pixels as the game keeps them, four bytes for each: nothing to change, only to copy. */
	void show(long pixels, int iw, int ih) {
		room(iw, ih);
		org.lwjgl.system.MemoryUtil.memCopy(pixels, texture.getPixels().getPointer(), iw * ih * 4L);
		texture.upload();
		last = null;
	}

	private void room(int iw, int ih) {
		count++;
		if (texture == null || texture.getPixels().getWidth() != iw || texture.getPixels().getHeight() != ih) {
			texture = new Smooth(iw, ih);
			Minecraft.getInstance().getTextureManager().register(id, texture); // closes the old one
		}
		if (w != iw || h != ih) PhoneUi.dirty();
		w = iw;
		h = ih;
	}

	/** Read between the pixels: a picture is never exactly as large as its place on the monitor. */
	static final class Smooth extends DynamicTexture {
		Smooth(int w, int h) {
			super(() -> "Resurgence Phone picture", new NativeImage(w, h, false));
			sampler = com.mojang.blaze3d.systems.RenderSystem.getSamplerCache().getClampToEdge(com.mojang.blaze3d.textures.FilterMode.LINEAR);
		}
	}

	void hide() {
		w = h = 0;
	}
}
