package dev.resurgence.phone.client;

import com.mojang.blaze3d.platform.NativeImage;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

/** Compares the right part of the picture, where the phone never is, with one marked before: finds pieces of world that are missing. */
public final class Side {
	private static int[] mark;
	private static int left, frames, odd;
	private static double worst;
	private static String name = "";

	/** "mark", "name" for one picture, or "name frames". */
	static void command(String arg) {
		String[] v = arg.split(" ");
		name = v[0];
		frames = odd = 0;
		worst = 0;
		left = v.length > 1 ? Integer.parseInt(v[1]) : 1;
	}

	private static int counting, seen, holes, low;
	private static long pass;

	/** Counts the frames in which the normal picture has fewer pieces of world than there are in view. */
	static void count(String arg) {
		name = arg.split(" ")[0];
		counting = Integer.parseInt(arg.split(" ")[1]);
		seen = holes = 0;
		low = 100;
		pass = Lens.passCount;
	}

	private static void count() {
		boolean lens = Lens.passCount != pass; // after the camera the list is that of the camera
		pass = Lens.passCount;
		counting--;
		if (!lens) {
			int now = Minecraft.getInstance().levelRenderer.getVisibleSections().size(), right = Math.max(1, Strip.inView());
			seen++;
			if (now * 100 / right < 90) holes++;
			low = Math.min(low, now * 100 / right);
		}
		if (counting == 0) Pilot.say("count " + name + " frames=" + seen + " holes=" + holes + " lowest=" + low + "% inView=" + Strip.inView() + " passes=" + Lens.passCount);
	}

	public static void frame() {
		if (counting > 0) count();
		if (left <= 0) return;
		boolean last = --left == 0, keep = name.equals("mark");
		String label = name;
		Minecraft mc = Minecraft.getInstance();
		Screenshot.takeScreenshot(mc.getMainRenderTarget(), img -> {
			try (img) {
				int[] now = part(img);
				if (keep) mark = now;
				double part = 0;
				for (int i = 0; i < now.length; i++) {
					int a = now[i], b = mark[i];
					if (Math.abs((a >> 16 & 255) - (b >> 16 & 255)) + Math.abs((a >> 8 & 255) - (b >> 8 & 255)) + Math.abs((a & 255) - (b & 255)) > 60) part += 100.0 / now.length;
				}
				frames++;
				if (part > 1.5) odd++;
				if (part > worst || last && worst == 0) {
					worst = part;
					img.writeToFile(Path.of("side-" + label + ".png"));
				}
				if (last) Pilot.say("side " + label + " frames=" + frames + " odd=" + odd + " worst=" + Math.round(worst * 10) / 10.0 + "% passes=" + Lens.passCount);
			} catch (java.io.IOException e) {
				Pilot.say("ERROR " + e);
			}
		});
	}

	private static int[] part(NativeImage img) {
		int x0 = img.getWidth() * 64 / 100, w = img.getWidth() - x0, h = img.getHeight() * 65 / 100;
		int[] px = new int[(w / 2) * (h / 2)];
		for (int i = 0; i < px.length; i++) px[i] = img.getPixel(x0 + i % (w / 2) * 2, i / (w / 2) * 2);
		return px;
	}
}
