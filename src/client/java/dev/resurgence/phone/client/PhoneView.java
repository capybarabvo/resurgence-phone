package dev.resurgence.phone.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.resurgence.phone.ResurgencePhone;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Vector3f;

/** Where the phone is and how it looks in first person. */
public final class PhoneView {
	private PhoneView() {}

	private static final Identifier BODY = ResurgencePhone.id("textures/item/body.png");
	/** Distance from the eye and height of the screen when the phone is raised. */
	private static final float NEAR = 0.9F, HEIGHT = 1.06F, WIDTH = HEIGHT / 2;
	private static final float EDGE = 0.02F, DEPTH = 0.045F, ROUND = 0.075F;

	/** The phone is in the left hand and the game goes on. */
	static boolean held;
	/** The player put the phone away during a call. */
	static boolean stowed;
	private static float raise, show, dip;
	private static long lastFrame;
	private static int usingSent;
	private static ItemStack model;
	/** Minecraft accounts of the friends who have the phone in hand now, and of those who only hold it while they play. */
	public static final Set<UUID> USING = new HashSet<>(), HOLDING = new HashSet<>();

	static boolean open() {
		return Minecraft.getInstance().screen instanceof PhoneScreen;
	}

	private static boolean wantsShow() {
		LocalPlayer p = Minecraft.getInstance().player;
		if (p == null) return false;
		return open() || held || CallClient.active() && CallClient.state != CallClient.State.INCOMING && !stowed;
	}

	/** True when the phone is in view, so its screen and camera must be alive. */
	static boolean visible() {
		return wantsShow() || show > 0.02F;
	}

	/** The phone as it looks from outside: a stick for the game, drawn with the phone's own model. It never leaves this client. */
	public static ItemStack model() {
		if (model == null) {
			model = new ItemStack(Items.STICK);
			model.set(DataComponents.ITEM_MODEL, ResurgencePhone.id("phone"));
		}
		return model;
	}

	/** True when the player can see the phone, raised or in the hand. */
	static boolean out() {
		return wantsShow();
	}

	/** 1 when the phone is held with the right arm, -1 with the left. It is never in the hand of the tools. */
	static int side(Avatar holder) {
		return holder.getMainArm() == HumanoidArm.RIGHT ? -1 : 1;
	}

	private static AvatarRenderState selfie;
	private static boolean selfieRight;

	/** In a selfie the phone is the camera: takes it out of the hand and turns the player towards it. Returns false outside of selfies. */
	public static boolean selfie(Avatar who, AvatarRenderState state, float partial) {
		if (!Lens.rendering || !Lens.front || who != Minecraft.getInstance().player) return false;
		selfie = state;
		selfieRight = side(who) > 0;
		(selfieRight ? state.rightHandItemState : state.leftHandItemState).clear();
		if (selfieRight) state.rightArmPose = HumanoidModel.ArmPose.EMPTY;
		else state.leftArmPose = HumanoidModel.ArmPose.EMPTY;
		state.bodyRot = who.getViewYRot(partial);
		state.yRot = selfieRight ? 12 : -12;
		state.xRot = Mth.clamp(state.xRot, -50, 50) * 0.6F;
		return true;
	}

	/** Stretches the arm of the selfie from the shoulder to the hand that holds the camera. */
	public static void reach(HumanoidModel<?> model, HumanoidRenderState state) {
		if (state != selfie || !Lens.rendering || state.swimAmount > 0 || state.isFallFlying || state.isAutoSpinAttack || state.isUpsideDown
				|| state.deathTime > 0 || state.hasPose(Pose.SLEEPING)) return;
		ModelPart arm = selfieRight ? model.rightArm : model.leftArm;
		// from the world to the space of the model, the way back of LivingEntityRenderer.submit
		float unit = 16 / (0.9375F * state.scale);
		Vector3f to = new Vector3f((float) (Lens.hand.x - state.x), (float) (Lens.hand.y - state.y) + (state.isCrouching ? state.scale / 8 : 0), (float) (Lens.hand.z - state.z))
				.rotateY((float) Math.toRadians(state.bodyRot - 180)).mul(-unit, -unit, unit).add(0, 1.501F * 16, 0).sub(arm.x, arm.y, arm.z);
		float flat = (float) Math.sqrt(to.x * to.x + to.z * to.z);
		arm.xRot = (float) -Math.atan2(flat, to.y);
		arm.yRot = (float) Math.atan2(-to.x, -to.z);
		arm.zRot = 0;
		arm.yScale = Mth.clamp(to.length() / 10, 0.6F, 3);
	}

	/** 0 when the phone is away, 1 when it is in the hand during the game, 2 when it is in use. */
	static int usingNow() {
		return Minecraft.getInstance().player == null || !wantsShow() ? 0 : open() || CallClient.active() ? 2 : 1;
	}

	/** The same for every player around. */
	public static int using(UUID player) {
		LocalPlayer me = Minecraft.getInstance().player;
		return me != null && me.getUUID().equals(player) ? usingNow() : HOLDING.contains(player) ? 1 : USING.contains(player) ? 2 : 0;
	}

	static void using(UUID player, int how) {
		USING.remove(player);
		HOLDING.remove(player);
		if (how > 0) (how == 1 ? HOLDING : USING).add(player);
	}

	static void tick() {
		int now = usingNow();
		if (now != usingSent) {
			usingSent = now;
			Friends.using(now);
		}
	}

	static void reset() {
		stowed = held = false;
		raise = show = dip = 0;
	}

	static void frame() {
		long now = System.nanoTime();
		float dt = Math.min(0.1F, (now - lastFrame) / 1.0e9F);
		lastFrame = now;
		float k = 1 - (float) Math.exp(-dt * 14);
		raise = approach(raise, open() ? 1 : 0, k);
		show = approach(show, wantsShow() ? 1 : 0, k);
		// a shield, or food in the left hand: the phone goes down while it is used
		LocalPlayer p = Minecraft.getInstance().player;
		dip = approach(dip, p != null && !open() && p.isUsingItem() && p.getUsedItemHand() == InteractionHand.OFF_HAND ? 1 : 0, k);
	}

	private static float approach(float v, float to, float k) {
		v += (to - v) * k;
		return Math.abs(to - v) < 0.002F ? to : v;
	}

	/** Turns a position in the window (-1..1, y up) into a position on the phone screen. */
	static double[] toScreen(double nx, double ny) {
		Minecraft mc = Minecraft.getInstance();
		float fov = mc.gameRenderer.getFov(mc.gameRenderer.getMainCamera(), 1, false);
		double t = Math.tan(Math.toRadians(fov / 2)) * NEAR;
		double x = nx * t * mc.getWindow().getWidth() / mc.getWindow().getHeight(), y = ny * t;
		return new double[] {(x / WIDTH + 0.5) * Ui.W, (0.5 - y / HEIGHT) * Ui.H};
	}

	/** Which hand shows the phone now, or null. */
	private static InteractionHand hand() {
		return visible() && dip < 0.7F ? InteractionHand.OFF_HAND : null;
	}

	/** Called for each hand in first person. Returns true when the normal item must not be drawn. */
	public static boolean renderHand(InteractionHand hand, PoseStack pose, SubmitNodeCollector out, int light) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer p = mc.player;
		if (p == null) return false;
		if (Lens.rendering) return true; // shader packs draw the hand with the world; the phone must not film itself
		InteractionHand mine = hand();
		if (mine == null) return false;
		if (hand != mine) return raise > 0.3F;
		HumanoidArm arm = hand == InteractionHand.MAIN_HAND ? p.getMainArm() : p.getMainArm().getOpposite();
		float side = arm == HumanoidArm.RIGHT ? 1 : -1;
		float r = raise * raise * (3 - 2 * raise);
		float drop = Math.max(1 - show, dip);

		pose.pushPose();
		if (!p.isInvisible()) {
			pose.pushPose();
			pose.translate(side * (0.16F - 0.42F * r), -0.16F - drop * 1.1F - 0.3F * r, 0.05F * r);
			pose.mulPose(Axis.ZP.rotationDegrees(side * 10));
			mc.gameRenderer.itemInHandRenderer.renderPlayerArm(pose, out, light, 0, 0, arm);
			pose.popPose();
		}
		// keep the whole phone inside narrow windows too
		float edge = 0.7F * 1.02F * mc.getWindow().getWidth() / mc.getWindow().getHeight() - 0.27F;
		pose.translate(side * Mth.lerp(r, Mth.clamp(edge, 0.3F, 0.66F), 0), Mth.lerp(r, -0.24F, 0) - drop * 1.3F, Mth.lerp(r, -1.02F, -NEAR));
		pose.mulPose(Axis.YP.rotationDegrees(-side * 16 * (1 - r)));
		pose.mulPose(Axis.ZP.rotationDegrees(-side * 4 * (1 - r)));
		pose.mulPose(Axis.XP.rotationDegrees(-6 * (1 - r)));
		float s = Mth.lerp(r, 0.68F, 1);
		pose.scale(s, s, s);
		device(pose, out, light);
		pose.popPose();
		return true;
	}

	private static void device(PoseStack pose, SubmitNodeCollector out, int light) {
		float w = WIDTH / 2, h = HEIGHT / 2, bw = w + EDGE, bh = h + EDGE;
		out.submitCustomGeometry(pose, RenderTypes.entityCutoutNoCull(BODY), (m, v) -> {
			body(m, v, light, bw, bh);
		});
		List<Ui.Quad> quads = PhoneUi.ui.quads;
		for (int i = 0; i < quads.size(); i++) {
			Ui.Quad q = quads.get(i);
			float z = 0.0015F + i * 0.0002F;
			float x0 = -w + q.x() / Ui.W * WIDTH, x1 = -w + (q.x() + q.w()) / Ui.W * WIDTH;
			float y0 = h - q.y() / Ui.H * HEIGHT, y1 = h - (q.y() + q.h()) / Ui.H * HEIGHT;
			out.order(1 + i).submitCustomGeometry(pose, RenderTypes.text(q.texture()),
					(m, v) -> screen(m, v, x0, y0, x1, y1, z, q.u0(), q.v0(), q.u1(), q.v1()));
		}
		if (PhoneUi.draws > 0) {
			float z = 0.002F + quads.size() * 0.0002F;
			out.order(2 + quads.size()).submitCustomGeometry(pose, RenderTypes.text(Ui.TEXTURE), (m, v) -> screen(m, v, -w, h, w, -h, z, 0, 0, 1, 1));
		}
	}

	private static void screen(PoseStack.Pose m, VertexConsumer v, float x0, float y0, float x1, float y1, float z, float u0, float v0, float u1, float v1) {
		int full = LightTexture.FULL_BRIGHT;
		v.addVertex(m, x0, y1, z).setColor(-1).setUv(u0, v1).setLight(full);
		v.addVertex(m, x1, y1, z).setColor(-1).setUv(u1, v1).setLight(full);
		v.addVertex(m, x1, y0, z).setColor(-1).setUv(u1, v0).setLight(full);
		v.addVertex(m, x0, y0, z).setColor(-1).setUv(u0, v0).setLight(full);
	}

	/** A plate with round corners. Texture: the front on the left half, the back on the right half, the frame in the middle. */
	private static void body(PoseStack.Pose m, VertexConsumer v, int light, float bw, float bh) {
		int steps = 6;
		// from the lower right corner up: each step gives a strip of the front and back and a piece of the frame on both sides
		float[] ys = new float[steps * 2 + 2], xs = new float[steps * 2 + 2];
		for (int i = 0; i <= steps; i++) {
			double a = Math.PI / 2 * i / steps;
			xs[i] = bw - ROUND + (float) Math.sin(a) * ROUND;
			ys[i] = -bh + ROUND - (float) Math.cos(a) * ROUND;
			xs[2 * steps + 1 - i] = xs[i];
			ys[2 * steps + 1 - i] = -ys[i];
		}
		float a = 0.485F, b = 0.515F;
		for (int i = 0; i < xs.length - 1; i++) {
			float x0 = xs[i], x1 = xs[i + 1], y0 = ys[i], y1 = ys[i + 1];
			float v0 = 0.5F - y0 / bh / 2, v1 = 0.5F - y1 / bh / 2;
			float l0 = u(-x0, bw), r0 = u(x0, bw), l1 = u(-x1, bw), r1 = u(x1, bw);
			vertex(m, v, light, 0, 0, 1, -x0, y0, 0, l0, v0);
			vertex(m, v, light, 0, 0, 1, x0, y0, 0, r0, v0);
			vertex(m, v, light, 0, 0, 1, x1, y1, 0, r1, v1);
			vertex(m, v, light, 0, 0, 1, -x1, y1, 0, l1, v1);
			vertex(m, v, light, 0, 0, -1, x0, y0, -DEPTH, 0.53125F + l0, v0);
			vertex(m, v, light, 0, 0, -1, -x0, y0, -DEPTH, 0.53125F + r0, v0);
			vertex(m, v, light, 0, 0, -1, -x1, y1, -DEPTH, 0.53125F + r1, v1);
			vertex(m, v, light, 0, 0, -1, x1, y1, -DEPTH, 0.53125F + l1, v1);
			float nx = y1 - y0, ny = x0 - x1, n = (float) Math.sqrt(nx * nx + ny * ny);
			face(m, v, light, nx / n, ny / n, 0, x0, y0, 0, x0, y0, -DEPTH, x1, y1, -DEPTH, x1, y1, 0, a, v1, b, v0);
			face(m, v, light, -nx / n, ny / n, 0, -x0, y0, -DEPTH, -x0, y0, 0, -x1, y1, 0, -x1, y1, -DEPTH, a, v1, b, v0);
		}
		face(m, v, light, 0, 1, 0, -xs[0], bh, 0, xs[0], bh, 0, xs[0], bh, -DEPTH, -xs[0], bh, -DEPTH, a, 0, b, 0.1F);
		face(m, v, light, 0, -1, 0, -xs[0], -bh, -DEPTH, xs[0], -bh, -DEPTH, xs[0], -bh, 0, -xs[0], -bh, 0, a, 0.9F, b, 1);
		// the power and volume keys
		key(m, v, light, bw, 0.12F, 0.24F);
		key(m, v, light, bw, 0.3F, 0.38F);
	}

	private static void key(PoseStack.Pose m, VertexConsumer v, int light, float x, float y0, float y1) {
		float z0 = -DEPTH * 0.7F, z1 = -DEPTH * 0.3F, x1 = x + 0.007F, a = 0.485F, b = 0.515F;
		face(m, v, light, 1, 0, 0, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, a, 0.4F, b, 0.5F);
		face(m, v, light, 0, 0, 1, x, y0, z1, x1, y0, z1, x1, y1, z1, x, y1, z1, a, 0.4F, b, 0.5F);
		face(m, v, light, 0, 1, 0, x, y1, z1, x1, y1, z1, x1, y1, z0, x, y1, z0, a, 0.4F, b, 0.5F);
	}

	private static float u(float x, float bw) {
		return (x / bw + 1) / 2 * 0.46875F;
	}

	private static void face(PoseStack.Pose m, VertexConsumer v, int light, float nx, float ny, float nz,
			float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz, float dx, float dy, float dz,
			float u0, float v0, float u1, float v1) {
		vertex(m, v, light, nx, ny, nz, ax, ay, az, u0, v1);
		vertex(m, v, light, nx, ny, nz, bx, by, bz, u1, v1);
		vertex(m, v, light, nx, ny, nz, cx, cy, cz, u1, v0);
		vertex(m, v, light, nx, ny, nz, dx, dy, dz, u0, v0);
	}

	private static void vertex(PoseStack.Pose m, VertexConsumer v, int light, float nx, float ny, float nz, float x, float y, float z, float u, float w) {
		v.addVertex(m, x, y, z).setColor(-1).setUv(u, w).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(m, nx, ny, nz);
	}
}
