package dev.resurgence.phone.client;

import com.mojang.blaze3d.platform.NativeImage;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

/** Reads the hotbar of every frame, with OpenGL and with Vulkan, and counts the frames in which it is not as in the one before. */
public final class Strip {
	private static int left, frames, odd, saved;
	private static double worst;
	private static long passes;
	private static int[] before;
	private static String name = "";

	static void start(String label, int count) {
		name = label;
		left = count;
		frames = odd = saved = 0;
		worst = 0;
		before = null;
		passes = Lens.passCount;
	}

	/** How many pieces of world the player's view should have now. */
	static int inView() {
		Minecraft mc = Minecraft.getInstance();
		var f = mc.gameRenderer.mainCamera().getCullFrustum();
		var list = new java.util.ArrayList<net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection>();
		mc.levelRenderer.sectionOcclusionGraph().addSectionsInFrustum(f, list, new java.util.ArrayList<>());
		return list.size();
	}

	public static void frame() {
		if (left <= 0) return;
		boolean last = --left == 0;
		int s = Minecraft.getInstance().getWindow().getGuiScale();
		Screenshot.takeScreenshot(Minecraft.getInstance().gameRenderer.mainRenderTarget(), img -> {
			try (img) {
				add(img, s, last);
			} catch (java.io.IOException e) {
				Pilot.say("ERROR " + e);
			}
		});
	}

	private static void add(NativeImage img, int s, boolean last) throws java.io.IOException {
		int w = 182 * s, h = 22 * s, x0 = (img.getWidth() - w) / 2, y0 = img.getHeight() - h, moved = 0;
		int[] now = new int[w * h];
		for (int i = 0; i < now.length; i++) {
			int c = now[i] = img.getPixel(x0 + i % w, y0 + i / w), o = before == null ? c : before[i];
			if (Math.abs((c >> 16 & 255) - (o >> 16 & 255)) + Math.abs((c >> 8 & 255) - (o >> 8 & 255)) + Math.abs((c & 255) - (o & 255)) > 40) moved++;
		}
		before = now;
		frames++;
		double part = moved * 100.0 / now.length;
		worst = Math.max(worst, part);
		if (part > 2) {
			odd++;
			if (saved < 3) img.writeToFile(Path.of("strip-" + name + "-" + saved++ + ".png"));
		}
		if (last) Pilot.say("strip " + name + " frames=" + frames + " odd=" + odd + " worst=" + (int) worst + "% passes=" + (Lens.passCount - passes));
	}
}
