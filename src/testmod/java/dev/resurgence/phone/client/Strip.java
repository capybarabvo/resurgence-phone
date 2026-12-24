package dev.resurgence.phone.client;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

/** Reads the hotbar in the window on every frame and counts the frames in which it is not as in the one before. OpenGL only. */
public final class Strip {
	private static int left, frames, odd, oddWithPass;
	private static double worst;
	private static long seen;
	private static byte[] before;
	private static String name = "";
	private static int saved;

	static void start(String label, int count) {
		name = label;
		left = count;
		frames = odd = oddWithPass = saved = 0;
		worst = 0;
		before = null;
		seen = Lens.passCount;
	}

	/** How many pieces of world the player's view should have now. */
	static int inView() {
		Minecraft mc = Minecraft.getInstance();
		var camera = mc.gameRenderer.getMainCamera();
		var f = new net.minecraft.client.renderer.culling.Frustum(new org.joml.Matrix4f().rotation(camera.rotation().conjugate(new org.joml.Quaternionf())),
				mc.gameRenderer.getProjectionMatrix(mc.gameRenderer.getFov(camera, 1, true)));
		f.prepare(camera.position().x, camera.position().y, camera.position().z);
		var list = new java.util.ArrayList<net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection>();
		mc.levelRenderer.getSectionOcclusionGraph().addSectionsInFrustum(f.offsetToFullyIncludeCameraCube(8), list, new java.util.ArrayList<>());
		return list.size();
	}

	public static void frame() {
		if (left <= 0) return;
		Minecraft mc = Minecraft.getInstance();
		int s = mc.getWindow().getGuiScale(), w = 182 * s, h = 22 * s;
		ByteBuffer px = BufferUtils.createByteBuffer(w * h * 4);
		int fbo = GL30.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING), pbo = GL30.glGetInteger(GL33.GL_PIXEL_PACK_BUFFER_BINDING);
		GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
		GL30.glBindBuffer(GL33.GL_PIXEL_PACK_BUFFER, 0);
		int[] keys = {GL30.GL_PACK_ROW_LENGTH, GL30.GL_PACK_SKIP_ROWS, GL30.GL_PACK_SKIP_PIXELS}, old = new int[3];
		for (int i = 0; i < 3; i++) {
			old[i] = GL30.glGetInteger(keys[i]);
			GL30.glPixelStorei(keys[i], 0);
		}
		GL30.glReadPixels((mc.getWindow().getWidth() - w) / 2, 0, w, h, GL30.GL_RGBA, GL30.GL_UNSIGNED_BYTE, px);
		for (int i = 0; i < 3; i++) GL30.glPixelStorei(keys[i], old[i]);
		GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, fbo);
		GL30.glBindBuffer(GL33.GL_PIXEL_PACK_BUFFER, pbo);
		byte[] now = new byte[px.remaining()];
		px.get(now);
		boolean pass = Lens.passCount != seen;
		seen = Lens.passCount;
		frames++;
		if (before != null && before.length == now.length) {
			int moved = 0;
			for (int i = 0; i < now.length; i += 4) if (Math.abs((now[i] & 255) - (before[i] & 255)) + Math.abs((now[i + 1] & 255) - (before[i + 1] & 255)) + Math.abs((now[i + 2] & 255) - (before[i + 2] & 255)) > 40) moved++;
			double part = moved * 400.0 / now.length;
			worst = Math.max(worst, part);
			if (part > 2) {
				odd++;
				if (pass) oddWithPass++;
				if (saved < 4) {
					String file = "strip-" + name + "-" + saved++ + (pass ? "-pass" : "") + ".png";
					Screenshot.takeScreenshot(mc.getMainRenderTarget(), img -> {
						try (img) {
							img.writeToFile(Path.of(file));
						} catch (java.io.IOException e) {
							Pilot.say("ERROR " + e);
						}
					});
				}
			}
		}
		before = now;
		if (--left == 0) Pilot.say("strip " + name + " frames=" + frames + " odd=" + odd + " oddWithPass=" + oddWithPass + " worst=" + (int) worst + "% passes=" + Lens.passCount);
	}
}
