package dev.resurgence.phone.client;

import dev.resurgence.phone.ResurgencePhone;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.fabricmc.loader.api.FabricLoader;
import org.lwjgl.opengl.ARBDirectStateAccess;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;

/**
 * Nvidium starts every picture with the pieces of world seen in the picture before, and adds only the ones that are new.
 * The phone camera is a second picture from another place, so some pieces would be missing in both. Here Nvidium is made
 * to forget the picture before: then it chooses all the pieces again. Works without Nvidium too, and uses no code of it.
 */
final class NvidiumHelp {
	private NvidiumHelp() {}

	static boolean off = !FabricLoader.getInstance().isModLoaded("nvidium");
	private static Field enabled, manager, pipeline, visibility, count;
	private static Method world, renderer, id;

	/** Between two pictures taken from different places. */
	static void forget() {
		if (off) return;
		try {
			if (enabled == null) find();
			if (!enabled.getBoolean(null)) return;
			Object w = world.invoke(null), m = w == null ? null : manager.get(w), r = m == null ? null : renderer.invoke(m);
			if (r == null) return;
			Object p = pipeline.get(r);
			GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
			ARBDirectStateAccess.nglClearNamedBufferData((int) id.invoke(visibility.get(p)), GL30.GL_R8UI, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_BYTE, 0);
			count.setInt(p, 0);
		} catch (ReflectiveOperationException | RuntimeException e) {
			off = true;
			ResurgencePhone.LOG.warn("This version of Nvidium is not known: the phone camera may leave holes in the world", e);
		}
	}

	private static void find() throws ReflectiveOperationException {
		Class<?> sodium = Class.forName("net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer");
		world = sodium.getMethod("instanceNullable");
		manager = field(sodium, "renderSectionManager");
		renderer = Class.forName("me.cortex.nvidium.sodiumCompat.INvidiumWorldRendererGetter").getMethod("getRenderer");
		pipeline = field(Class.forName("me.cortex.nvidium.NvidiumWorldRenderer"), "renderPipeline");
		Class<?> p = Class.forName("me.cortex.nvidium.RenderPipeline");
		visibility = field(p, "sectionVisibility");
		count = field(p, "prevRegionCount");
		id = Class.forName("me.cortex.nvidium.gl.buffers.Buffer").getMethod("getId");
		enabled = field(Class.forName("me.cortex.nvidium.Nvidium"), "IS_ENABLED");
	}

	private static Field field(Class<?> c, String name) throws NoSuchFieldException {
		Field f = c.getDeclaredField(name);
		f.setAccessible(true);
		return f;
	}
}
