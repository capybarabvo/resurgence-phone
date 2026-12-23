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

	Moving(String name) {
		id = ResurgencePhone.id(name);
	}

	void show(BufferedImage img) {
		int iw = img.getWidth(), ih = img.getHeight();
		if (texture == null || texture.getPixels().getWidth() != iw || texture.getPixels().getHeight() != ih) {
			texture = new DynamicTexture(() -> "Resurgence Phone video", new NativeImage(iw, ih, false));
			Minecraft.getInstance().getTextureManager().register(id, texture); // closes the old one
		}
		Pictures.copy(img, texture.getPixels(), true);
		texture.upload();
		if (w != iw || h != ih) PhoneUi.dirty();
		w = iw;
		h = ih;
	}

	void hide() {
		w = h = 0;
	}
}
