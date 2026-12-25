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

	private static long[] times;
	private static int timed;
	private static String timeName;

	/** Time between the pictures of the game: the usual one, the slow ones and the slowest. */
	static void time(String label, int count) {
		timeName = label;
		times = new long[count + 1];
		timed = 0;
	}

	private static void clock() {
		if (times == null) return;
		times[timed++] = System.nanoTime();
		if (timed < times.length) return;
		long[] d = new long[timed - 1];
		for (int i = 0; i < d.length; i++) d[i] = times[i + 1] - times[i];
		double sum = java.util.Arrays.stream(d).sum() / 1e6;
		java.util.Arrays.sort(d);
		times = null;
		Pilot.say(String.format(java.util.Locale.ROOT, "time %s avg=%.2f half=%.2f p95=%.2f p99=%.2f worst=%.2f ms", timeName, sum / d.length, d[d.length / 2] / 1e6, d[d.length * 95 / 100] / 1e6, d[d.length * 99 / 100] / 1e6, d[d.length - 1] / 1e6));
	}

	public static void frame() {
		clock();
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
