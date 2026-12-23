package dev.resurgence.phone.client;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

/** Reads the window itself on every frame and counts the frames that suddenly go dark. */
public final class Flash {
	static int left, frames, dark, darkWithPass, passes;
	static String name = "";
	static double low, high, sum;
	private static double usual;
	private static long seen;
	private static boolean saved;
	private static final ByteBuffer PIXEL = BufferUtils.createByteBuffer(4);

	static void start(String label, int count) {
		name = label;
		left = count;
		frames = dark = darkWithPass = passes = 0;
		sum = high = usual = 0;
		low = 999;
		seen = Lens.passCount;
		saved = false;
	}

	public static void frame() {
		if (left <= 0) return;
		Minecraft mc = Minecraft.getInstance();
		int w = mc.getWindow().getWidth(), h = mc.getWindow().getHeight();
		int fbo = GL30.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING), pbo = GL30.glGetInteger(GL33.GL_PIXEL_PACK_BUFFER_BINDING);
		GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
		GL30.glBindBuffer(GL33.GL_PIXEL_PACK_BUFFER, 0);
		double light = 0;
		for (int i = 0; i < 36; i++) {
			GL30.glReadPixels(w * (i % 6 * 2 + 1) / 12, h * (i / 6 * 2 + 1) / 12, 1, 1, GL30.GL_RGBA, GL30.GL_UNSIGNED_BYTE, PIXEL);
			light += ((PIXEL.get(0) & 255) + (PIXEL.get(1) & 255) + (PIXEL.get(2) & 255)) / 108.0;
		}
		GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, fbo);
		GL30.glBindBuffer(GL33.GL_PIXEL_PACK_BUFFER, pbo);
		boolean pass = Lens.passCount != seen;
		seen = Lens.passCount;
		if (pass) passes++;
		frames++;
		sum += light;
		low = Math.min(low, light);
		high = Math.max(high, light);
		if (frames > 5 && Math.abs(light - usual) > Math.max(4, usual * 0.15)) {
			dark++;
			if (pass) darkWithPass++;
			if (!saved) {
				saved = true;
				Screenshot.takeScreenshot(mc.getMainRenderTarget(), img -> {
					try (img) {
						img.writeToFile(Path.of("dark-" + name + ".png"));
					} catch (java.io.IOException e) {
						Pilot.say("ERROR " + e);
					}
				});
			}
		} else {
			usual = usual == 0 ? light : usual * 0.9 + light * 0.1;
		}
		if (--left == 0) Pilot.say("flash " + name + " frames=" + frames + " passes=" + passes + " dark=" + dark + " darkWithPass=" + darkWithPass
				+ " light=" + Math.round(low) + ".." + Math.round(sum / frames) + ".." + Math.round(high));
	}
}
