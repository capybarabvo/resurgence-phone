package dev.resurgence.phone.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

/** Reads the finished picture of every frame, with OpenGL and with Vulkan, and counts the frames that suddenly go dark. */
public final class Flash {
	private static int left, frames, dark;
	private static String name = "";
	private static double low, high, sum, usual;
	private static long passes;

	static void start(String label, int count) {
		name = label;
		left = count;
		frames = dark = 0;
		sum = high = usual = 0;
		low = 999;
		passes = Lens.passCount;
	}

	public static void frame() {
		if (left <= 0) return;
		boolean last = --left == 0;
		Screenshot.takeScreenshot(Minecraft.getInstance().gameRenderer.mainRenderTarget(), img -> {
			try (img) {
				add(img, last);
			}
		});
	}

	private static void add(NativeImage img, boolean last) {
		double light = 0;
		for (int i = 0; i < 36; i++) {
			int c = img.getPixel(img.getWidth() * (i % 6 * 2 + 1) / 12, img.getHeight() * (i / 6 * 2 + 1) / 12);
			light += ((c >> 16 & 255) + (c >> 8 & 255) + (c & 255)) / 108.0;
		}
		frames++;
		sum += light;
		low = Math.min(low, light);
		high = Math.max(high, light);
		if (frames > 5 && Math.abs(light - usual) > Math.max(4, usual * 0.15)) dark++;
		else usual = usual == 0 ? light : usual * 0.9 + light * 0.1;
		if (last) Pilot.say("flash " + name + " frames=" + frames + " passes=" + (Lens.passCount - passes) + " dark=" + dark
				+ " light=" + Math.round(low) + ".." + Math.round(sum / frames) + ".." + Math.round(high));
	}
}
