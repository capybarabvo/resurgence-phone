package dev.resurgence.phone.client;

import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.resource.CrossFrameResourcePool;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.resurgence.phone.ResurgencePhone;
import java.awt.image.BufferedImage;
import java.lang.reflect.Method;
import java.nio.ByteOrder;
import java.util.OptionalInt;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.PerspectiveProjectionMatrixBuffer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;

/**
 * The phone camera. Draws the world a second time into its own texture through the normal level renderer,
 * so Sodium and the other renderers see an ordinary world pass with a different camera.
 */
public final class Lens {
	private Lens() {}

	public static final Identifier TEXTURE = ResurgencePhone.id("lens");
	private static final RenderPipeline PIPELINE = RenderPipeline.builder()
			.withLocation(ResurgencePhone.id("pipeline/lens"))
			.withVertexShader("core/screenquad")
			.withFragmentShader(ResurgencePhone.id("core/lens"))
			.withSampler("InSampler").withSampler("DepthSampler")
			.withUniform("LensInfo", UniformType.UNIFORM_BUFFER)
			.withDepthWrite(false).withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
			.withVertexFormat(DefaultVertexFormat.EMPTY, VertexFormat.Mode.TRIANGLES)
			.build();

	// what the current app asks for
	public static boolean wanted, front, portrait, night;
	public static float zoom = 1;
	public static int filter, width = 360, height = 720, fps = 20;

	/** True while the extra pass is running. */
	public static boolean rendering;
	/** Size of the picture now in {@link #TEXTURE}; 0 before the first one. */
	public static int readyW, readyH;

	// arguments of the last normal world pass, stored by LevelRendererMixin
	public static GpuBufferSlice fog;
	public static Vector4f fogColor;
	public static boolean sky;

	/** Where the hand that takes the selfie is, in the world. */
	static Vec3 hand = Vec3.ZERO;

	private static RenderTarget raw, out;
	private static GpuBuffer info;
	private static PerspectiveProjectionMatrixBuffer projection;
	private static CrossFrameResourcePool pool;
	private static long lastPass;
	private static int failures;
	private static Consumer<BufferedImage> shot;
	private static float shotLight;
	public static long passCount, passNanos;

	private static final class LensTexture extends AbstractTexture {
		void point(RenderTarget t) {
			texture = t.getColorTexture();
			textureView = t.getColorTextureView();
			sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
		}
		@Override public void close() {} // the render target owns the texture
	}

	private static final LensTexture HANDLE = new LensTexture();

	/** Takes a picture at double size on the next frame. */
	public static void shoot(boolean flash, Consumer<BufferedImage> result) {
		shot = result;
		shotLight = flash ? 1.1F : 0;
	}

	/** Called right after the normal world pass. */
	public static void afterWorld(GameRenderer renderer, DeltaTracker delta) {
		if ((!wanted && shot == null) || rendering || failures > 3 || fog == null) return;
		long now = System.nanoTime();
		if (shot == null && now - lastPass < 1_000_000_000L / fps) return;
		lastPass = now;
		Consumer<BufferedImage> photo = shot;
		shot = null;
		int k = photo == null ? 1 : 2;
		try {
			pass(renderer, delta, width * k, height * k, photo == null ? 0 : shotLight);
			if (photo != null) {
				Screenshot.takeScreenshot(out, image -> {
					try (image) {
						photo.accept(Pictures.fromNative(image));
					}
				});
			}
			failures = 0;
			passCount++;
			passNanos += System.nanoTime() - now;
		} catch (RuntimeException e) {
			ResurgencePhone.LOG.error("The phone camera failed", e);
			if (++failures > 3) ResurgencePhone.LOG.error("Phone camera turned off until the next world");
		}
	}

	static void reset() {
		failures = 0;
		wanted = false;
		shot = null;
		readyW = readyH = 0;
		fog = null;
	}

	private static final ExecutorService READER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Resurgence Phone pictures");
		t.setDaemon(true);
		return t;
	});
	private static final AtomicInteger reading = new AtomicInteger();
	/** For the tests: how long the game waited for the pictures read back. */
	static long readCount, readNanos;

	/**
	 * Reads the current picture back, shrunk by a whole factor; the result comes on another thread. False when it cannot now.
	 * The game's own screenshot takes the pixels one by one while everything waits, far too slow for a video. With many graphics
	 * cards that memory is slow however it is read, so another thread does it: the memory may be used by all until it is given back.
	 */
	static boolean read(int shrink, Consumer<BufferedImage> result) {
		if (out == null || readyW == 0 || out.width % shrink != 0 || out.height % shrink != 0 || reading.get() > 3) return false;
		int w = out.width, h = out.height;
		long began = System.nanoTime();
		GpuBuffer buffer = RenderSystem.getDevice().createBuffer(() -> "Resurgence Phone picture",
				GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_HINT_CLIENT_STORAGE | GpuBuffer.USAGE_COPY_DST, 4L * w * h);
		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		reading.incrementAndGet();
		encoder.copyTextureToBuffer(out.getColorTexture(), buffer, 0, () -> {
			long back = System.nanoTime();
			GpuBuffer.MappedView view;
			try {
				view = encoder.mapBuffer(buffer, true, false);
			} catch (RuntimeException e) {
				reading.decrementAndGet();
				buffer.close();
				throw e;
			}
			READER.execute(() -> {
				int[] px = new int[w * h];
				try {
					view.data().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(px);
				} finally {
					Minecraft.getInstance().execute(() -> {
						view.close();
						buffer.close();
						reading.decrementAndGet();
					});
				}
				result.accept(Pictures.fromCard(px, w, h, shrink));
			});
			readNanos += System.nanoTime() - back;
		}, 0);
		readCount++;
		readNanos += System.nanoTime() - began;
		return true;
	}

	private static void pass(GameRenderer renderer, DeltaTracker delta, int w, int h, float extraLight) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer player = mc.player;
		if (player == null || mc.level == null) return;
		// Shader packs keep pictures as large as the window: use the same size and take the middle of it
		boolean pack = shaderPack();
		int rw = pack ? mc.getMainRenderTarget().width : w, rh = pack ? mc.getMainRenderTarget().height : h;
		float want = (float) w / h, have = (float) rw / rh, cropX = Math.min(1, want / have), cropY = Math.min(1, have / want);
		if (raw == null) {
			raw = new TextureTarget("Resurgence Phone raw", rw, rh, true);
			out = new TextureTarget("Resurgence Phone lens", w, h, false);
			info = RenderSystem.getDevice().createBuffer(() -> "Resurgence Phone lens info", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, 32);
			projection = new PerspectiveProjectionMatrixBuffer("resurgence_phone lens");
			pool = new CrossFrameResourcePool(3);
		}
		if (raw.width != rw || raw.height != rh) raw.resize(rw, rh);
		if (out.width != w || out.height != h) out.resize(w, h);

		float partial = delta.getGameTimeDeltaPartialTick(true);
		Camera camera = renderer.getMainCamera();
		Vec3 oldPos = camera.position();
		float oldX = camera.xRot(), oldY = camera.yRot();
		boolean oldDetached = camera.isDetached();
		RenderTarget oldMain = mc.mainRenderTarget;
		RenderTarget oldOutline = mc.levelRenderer.entityOutlineTarget;

		rendering = true;
		// the world pass leaves its fog on, and the items of the hotbar drawn afterwards would be covered by it
		GpuBufferSlice oldFog = RenderSystem.getShaderFog();
		RenderSystem.backupProjectionMatrix();
		try {
			aim(mc, camera, player, partial);
			NvidiumHelp.forget();
			lend(oldMain, raw);
			mc.mainRenderTarget = raw;
			mc.levelRenderer.entityOutlineTarget = null;
			updateGlobals(mc, renderer, delta, camera, rw, rh);
			renderer.extractCamera(partial);

			// tall call pictures need a wider view; on its side the phone sees as much along its long edge as when it stands
			double half = Math.tan(Math.toRadians(!front ? 35 : Math.max(w, h) > Math.min(w, h) * 3 / 2 ? 40 : 30)) * Math.min(1, h / (double) w) / zoom / cropY;
			Matrix4f proj = new Matrix4f().perspective((float) (2 * Math.atan(half)), have, 0.05F, renderer.getDepthFar());
			Matrix4f view = new Matrix4f().rotation(camera.rotation().conjugate(new Quaternionf()));
			RenderSystem.setProjectionMatrix(projection.getBuffer(proj), ProjectionType.PERSPECTIVE);
			mc.levelRenderer.prevCamRotX = Double.NaN; // what is in view has to be chosen again, now and in the next normal frame
			mc.levelRenderer.renderLevel(pool, delta, false, camera, view, proj, proj, fog, fogColor, sky);
			renderer.getFeatureRenderDispatcher().renderAllFeatures();
			renderer.renderBuffers.bufferSource().endBatch();
			pool.endFrame();
			develop(renderer.getDepthFar(), w, h, cropX, cropY, extraLight);
		} finally {
			NvidiumHelp.forget();
			giveBack(oldMain);
			mc.levelRenderer.prevCamRotX = Double.NaN;
			mc.mainRenderTarget = oldMain;
			mc.levelRenderer.entityOutlineTarget = oldOutline;
			camera.detached = oldDetached;
			camera.setRotation(oldY, oldX);
			camera.setPosition(oldPos);
			renderer.extractCamera(partial);
			updateGlobals(mc, renderer, delta, camera, mc.getWindow().getWidth(), mc.getWindow().getHeight());
			RenderSystem.restoreProjectionMatrix();
			RenderSystem.setShaderFog(oldFog);
			rendering = false;
		}
		HANDLE.point(out);
		if (readyW == 0) mc.getTextureManager().register(TEXTURE, HANDLE);
		readyW = w;
		readyH = h;
	}

	private static GpuTexture color, depth;
	private static GpuTextureView colorView, depthView;
	private static int fullW, fullH;

	/**
	 * Some mods (Skyboxify for one) keep the main render target from the start of the game and draw into it directly.
	 * During the extra pass that object shows the camera's textures, or their sky would cover the player's whole view.
	 */
	private static void lend(RenderTarget main, RenderTarget camera) {
		color = main.colorTexture;
		colorView = main.colorTextureView;
		depth = main.depthTexture;
		depthView = main.depthTextureView;
		fullW = main.width;
		fullH = main.height;
		main.colorTexture = camera.colorTexture;
		main.colorTextureView = camera.colorTextureView;
		main.depthTexture = camera.depthTexture;
		main.depthTextureView = camera.depthTextureView;
		main.width = camera.width;
		main.height = camera.height;
	}

	private static void giveBack(RenderTarget main) {
		if (color == null) return;
		main.colorTexture = color;
		main.colorTextureView = colorView;
		main.depthTexture = depth;
		main.depthTextureView = depthView;
		main.width = fullW;
		main.height = fullH;
		color = depth = null;
		colorView = depthView = null;
	}

	private static BooleanSupplier iris;

	/** True while Iris draws the world with a shader pack. Works without Iris too. */
	private static boolean shaderPack() {
		if (iris == null) {
			iris = () -> false;
			if (FabricLoader.getInstance().isModLoaded("iris")) {
				try {
					Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
					Object instance = api.getMethod("getInstance").invoke(null);
					Method used = api.getMethod("isShaderPackInUse");
					iris = () -> {
						try {
							return (boolean) used.invoke(instance);
						} catch (ReflectiveOperationException e) {
							return false;
						}
					};
				} catch (ReflectiveOperationException e) {
					ResurgencePhone.LOG.warn("This version of Iris is not known", e);
				}
			}
		}
		return iris.getAsBoolean();
	}

	/** Places the camera at the eyes, or at arm's length looking back for a selfie. */
	private static void aim(Minecraft mc, Camera camera, LocalPlayer player, float partial) {
		Vec3 eye = player.getEyePosition(partial);
		float yaw = player.getViewYRot(partial), pitch = player.getViewXRot(partial);
		if (!front) {
			camera.detached = false;
			camera.setRotation(yaw, pitch);
			Vec3 down = eye.add(0, -PhoneView.lensDrop() * player.getScale(), 0);
			if (down.y < eye.y) {
				HitResult floor = mc.level.clip(new ClipContext(eye, down, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player));
				if (floor.getType() != HitResult.Type.MISS) down = eye.lerp(floor.getLocation(), 0.85);
			}
			camera.setPosition(down);
			return;
		}
		float scale = player.getScale();
		int side = PhoneView.side(player);
		Vec3 dir = Vec3.directionFromRotation(Mth.clamp(pitch, -50, 50) * 0.6F, yaw + 14 * side);
		Vec3 target = eye.add(dir.scale(1.4 * scale)).add(0, (0.08 - PhoneView.lensDrop()) * scale, 0);
		HitResult hit = mc.level.clip(new ClipContext(eye, target, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player));
		if (hit.getType() != HitResult.Type.MISS) {
			target = eye.lerp(hit.getLocation(), 0.85);
		}
		Vec3 look = eye.add(0, -0.12 * scale, 0).subtract(target);
		float backYaw = (float) Math.toDegrees(Mth.atan2(-look.x, look.z));
		float backPitch = (float) Math.toDegrees(-Mth.atan2(look.y, Math.sqrt(look.x * look.x + look.z * look.z)));
		camera.detached = true;
		camera.setRotation(backYaw, backPitch);
		camera.setPosition(target);
		// just below the picture, so the arm comes from the shoulder and leaves through the lower edge
		hand = target.add(look.normalize().scale(0.12 * scale)).add(Vec3.directionFromRotation(0, yaw + 90).scale(0.14 * side * scale)).add(0, -0.36 * scale, 0);
	}

	private static void updateGlobals(Minecraft mc, GameRenderer renderer, DeltaTracker delta, Camera camera, int w, int h) {
		renderer.getGlobalSettingsUniform().update(w, h, mc.options.glintStrength().get(), mc.level.getGameTime(), delta,
				mc.options.getMenuBackgroundBlurriness(), camera,
				mc.options.textureFiltering().get() == net.minecraft.client.TextureFilteringMethod.RGSS);
	}

	/** Copies the raw picture to the final one, applying light, filter and portrait blur. */
	private static void develop(float far, int w, int h, float cropX, float cropY, float extraLight) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var data = Std140Builder.onStack(stack, 32)
					.putVec4((night ? 1.3F : 0) + extraLight, filter, portrait ? 1 : 0, far)
					.putVec4(w, h, cropX, cropY).get();
			RenderSystem.getDevice().createCommandEncoder().writeToBuffer(info.slice(), data);
		}
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "Resurgence Phone lens", out.getColorTextureView(), OptionalInt.empty())) {
			pass.setPipeline(PIPELINE);
			pass.setUniform("LensInfo", info);
			pass.bindTexture("InSampler", raw.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			pass.bindTexture("DepthSampler", raw.getDepthTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
			pass.draw(0, 3);
		}
	}
}
