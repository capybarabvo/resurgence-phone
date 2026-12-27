package dev.resurgence.phone.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.resurgence.phone.ResurgencePhone;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.multiplayer.ServerReconfigScreen;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Vector3f;

/** Where the phone is and how it looks in first person. */
public final class PhoneView {
	private PhoneView() {}

	/** Distance from the eye and height of the screen when the phone is raised. */
	private static final float NEAR = 0.9F, HEIGHT = 1.06F, WIDTH = HEIGHT / 2;
	private static final float EDGE = 0.02F, SEAM = 0.004F;
	/** How far the phone goes down in use and in the hand, and how far its camera, in blocks. */
	private static final float LOW = 0.68F, LOW_HAND = 0.16F, LOW_LENS = 1.15F;

	/** The phone is in the left hand and the game goes on. */
	static boolean held;
	/** The player put the phone away during a call. */
	static boolean stowed;
	private static float raise, show, dip, low, lowTo;
	/** 1 when the phone lies on its side. */
	private static float turn;
	private static long lastFrame;
	private static int usingSent;
	private static Look lookSent;

	/** Which phone it is and its colours, 0 for the ones it was born with. */
	record Look(String model, int back, int frame) {
		static Look mine() {
			return new Look(Phones.now().key(), Store.settings.back, Store.settings.frame);
		}
	}

	private static final java.util.Map<Look, ItemStack> MODELS = new java.util.HashMap<>();
	/** The phones of the friends. */
	private static final java.util.Map<UUID, Look> THEIRS = new java.util.HashMap<>();
	/** Minecraft accounts of the friends who have the phone in hand now, and of those who only hold it while they play. */
	public static final Set<UUID> USING = new HashSet<>(), HOLDING = new HashSet<>();

	static boolean open() {
		return Minecraft.getInstance().screen instanceof PhoneScreen;
	}

	private static boolean wantsShow() {
		LocalPlayer p = Minecraft.getInstance().player;
		if (p == null) return held && loading();
		return open() || held || CallClient.active() && CallClient.state != CallClient.State.INCOMING && !stowed;
	}

	/** True when the phone is in view, so its screen and camera must be alive. */
	static boolean visible() {
		return wantsShow() || show > 0.02F;
	}

	/** The phone as it looks from outside: a stick for the game, drawn with the phone's own model. It never leaves this client. */
	public static ItemStack model(UUID player) {
		LocalPlayer me = Minecraft.getInstance().player;
		Look look = me != null && me.getUUID().equals(player) ? Look.mine() : THEIRS.getOrDefault(player, new Look("", 0, 0));
		if (MODELS.size() > 200) MODELS.clear();
		return MODELS.computeIfAbsent(look, k -> {
			Phones.Model m = Phones.of(k.model);
			boolean plain = k.back != 0 || k.frame != 0;
			ItemStack s = new ItemStack(Items.STICK);
			s.set(DataComponents.ITEM_MODEL, ResurgencePhone.id((m.key().isEmpty() ? "phone" : "phone_" + m.key()) + (plain ? "_plain" : "")));
			if (plain) s.set(DataComponents.CUSTOM_MODEL_DATA, new net.minecraft.world.item.component.CustomModelData(List.of(), List.of(), List.of(), List.of(m.back(k.back), m.frame(k.frame))));
			return s;
		});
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

	static void using(UUID player, int how, Look look) {
		THEIRS.put(player, look);
		USING.remove(player);
		HOLDING.remove(player);
		if (how > 0) (how == 1 ? HOLDING : USING).add(player);
		else Screens.forget(player);
	}

	static void tick() {
		int now = usingNow();
		if (now != usingSent || !Look.mine().equals(lookSent)) {
			usingSent = now;
			lookSent = Look.mine();
			Friends.using(now);
		}
	}

	/** The game shows one of its pages for a world that is not there yet, or not any more. */
	static boolean loading() {
		return switch (Minecraft.getInstance().screen) {
			case LevelLoadingScreen s -> true;
			case ConnectScreen s -> true;
			case ServerReconfigScreen s -> true;
			case GenericMessageScreen s -> true;
			case ProgressScreen s -> true;
			case null, default -> false;
		};
	}

	private static final Moving BODY = new Moving("body", false);
	private static java.util.List<Object> bodyOf;

	/** Without a world there is no hand to hold the phone: it is drawn flat over the page, about where the hand has it. */
	static void whileLoading(GuiGraphics g) {
		if (!held || !loading()) return;
		frame();
		PhoneUi.frame();
		Ui ui = PhoneUi.MAIN;
		if (ui.texture() == null) return;
		boolean lie = ui.shownWide();
		int cw = (lie ? Ui.H : Ui.W) * Ui.S, ch = (lie ? Ui.W : Ui.H) * Ui.S, edge = 4 * Ui.S;
		int frame = Store.settings.frame == 0 ? 0xFF1B1C20 : 0xFF000000 | Store.settings.frame;
		java.util.List<Object> of = java.util.List.of(lie, frame, Phones.now().corner());
		if (!of.equals(bodyOf)) {
			bodyOf = of;
			var img = new java.awt.image.BufferedImage(cw + edge * 2, ch + edge * 2, java.awt.image.BufferedImage.TYPE_INT_ARGB);
			var p = img.createGraphics();
			p.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
			int r = (int) (Phones.now().corner() * Ui.S * 2) + edge * 2;
			p.setColor(new java.awt.Color(frame));
			p.fillRoundRect(0, 0, img.getWidth(), img.getHeight(), r, r);
			p.setColor(new java.awt.Color(0x080809)); // as the corners of the screen
			p.fillRoundRect(Ui.S, Ui.S, img.getWidth() - 2 * Ui.S, img.getHeight() - 2 * Ui.S, r - Ui.S, r - Ui.S);
			p.dispose();
			BODY.show(img);
		}
		float k = g.guiHeight() * 0.55F / (Ui.H * Ui.S);
		boolean right = Minecraft.getInstance().options.mainHand().get() == HumanoidArm.LEFT;
		float x = Math.max(g.guiWidth() * 0.21F, cw * k / 2 + 12);
		g.pose().pushMatrix();
		g.pose().translate(right ? g.guiWidth() - x : x, g.guiHeight() * (lie ? 0.78F : 0.69F));
		g.pose().rotate((float) Math.toRadians(right ? 4 : -4));
		g.pose().scale(k, k);
		g.pose().translate(-cw / 2F, -ch / 2F);
		g.blit(BODY.id, -edge, -edge, cw + edge, ch + edge, 0, 1, 0, 1);
		for (Ui.Quad q : ui.quads) {
			if (q.texture().equals(Lens.TEXTURE)) continue; // nothing to film here
			g.blit(q.texture(), Math.round(q.x() * Ui.S), Math.round(q.y() * Ui.S), Math.round((q.x() + q.w()) * Ui.S), Math.round((q.y() + q.h()) * Ui.S), q.u0(), q.u1(), q.v0(), q.v1());
		}
		if (Fx.snows(ui, false)) Fx.flakes(false, cw / (double) Ui.S, ch / (double) Ui.S, (fx, fy, size, alpha) -> {
			int s = (int) Math.ceil(size * 2 * Ui.S), px = (int) (fx * Ui.S) - s / 2, py = (int) (fy * Ui.S) - s / 2;
			if (px > 0 && py > 0 && px + s < cw && py + s < ch) g.blit(RenderPipelines.GUI_TEXTURED, Fx.dot(), px, py, 0, 0, s, s, 32, 32, 32, 32, alpha << 24 | 0xFFFFFF);
		});
		g.blit(ui.texture(), 0, 0, cw, ch, 0, 1, 0, 1);
		g.pose().popMatrix();
	}

	/** Past the half of the turn, when the screen changes its shape. */
	static boolean lying() {
		return laid;
	}

	private static boolean laid;
	private static long upTo;


	/** The camera can be held lower, to see the game over the phone and to film from there. */
	static void lower(int steps) {
		if (!lowers()) return;
		lowTo = Mth.clamp(lowTo + steps * 0.2F, 0, 1);
	}

	private static boolean lowers() {
		return PhoneUi.app == PhoneUi.App.CAMERA || CallClient.state == CallClient.State.CONNECTED && CallClient.camera;
	}

	/** How many blocks below the eyes the camera is. */
	static float lensDrop() {
		return low * LOW_LENS;
	}

	/** 1 when a phone that folds is open. */
	static float unfolded() {
		return Phones.now().fold() ? raise * raise * (3 - 2 * raise) : 0;
	}

	static void frame() {
		long now = System.nanoTime();
		float dt = Math.min(0.1F, (now - lastFrame) / 1.0e9F);
		lastFrame = now;
		float k = 1 - (float) Math.exp(-dt * 14);
		raise = approach(raise, open() ? 1 : 0, k);
		show = approach(show, wantsShow() ? 1 : 0, k);
		if (!visible()) PhoneUi.turned = false; // back in the pocket
		turn = approach(turn, PhoneUi.wide() ? 1 : 0, 1 - (float) Math.exp(-dt * 9));
		long time = System.currentTimeMillis();
		// a page that has not turned yet turns with the phone, as on a real one: better than a black screen
		if (turn > 0.5F == laid) upTo = time + 1200;
		else if (PhoneUi.app != PhoneUi.App.TUBE || Tube.turned(!laid) || time > upTo) laid = !laid;
		if (!lowers()) lowTo = 0;
		low = approach(low, lowTo, k);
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
		float size = Phones.now().size() * wide(1), a = angle();
		double wx = nx * t * mc.getWindow().getWidth() / mc.getWindow().getHeight() / size, wy = (ny * t + low * LOW) / size;
		double x = wx * Math.cos(a) + wy * Math.sin(a) - unfolded() * WIDTH / 2, y = wy * Math.cos(a) - wx * Math.sin(a);
		double px = (x / WIDTH + 0.5) * Ui.W, py = (0.5 - y / HEIGHT) * Ui.H;
		return lying() ? new double[] {py, Ui.W - px} : new double[] {px, py};
	}

	/** How far the phone has turned on its side. */
	private static float angle() {
		return (float) Math.PI / 2 * turn * turn * (3 - 2 * turn);
	}

	/** There is more room for a phone on its side in front of the eyes. */
	private static float wide(float raised) {
		return 1 + 0.35F * turn * raised * (1 - unfolded());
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
			pose.translate(side * (0.16F - 0.42F * r), -0.16F - drop * 1.1F - 0.3F * r - low * LOW_HAND, 0.05F * r);
			pose.mulPose(Axis.ZP.rotationDegrees(side * 10));
			mc.gameRenderer.itemInHandRenderer.renderPlayerArm(pose, out, light, 0, 0, arm);
			pose.popPose();
		}
		// keep the whole phone inside narrow windows too
		float edge = 0.7F * 1.02F * mc.getWindow().getWidth() / mc.getWindow().getHeight() - 0.27F - 0.14F * turn;
		pose.translate(side * Mth.lerp(r, Mth.clamp(edge, 0.3F, 0.66F - 0.16F * turn), 0), Mth.lerp(r, -0.24F, 0) - drop * 1.3F - low * Mth.lerp(r, LOW_HAND, LOW), Mth.lerp(r, -1.02F, -NEAR));
		pose.mulPose(Axis.YP.rotationDegrees(-side * 16 * (1 - r)));
		pose.mulPose(Axis.ZP.rotationDegrees(-side * 4 * (1 - r)));
		pose.mulPose(Axis.XP.rotationDegrees(-6 * (1 - r)));
		float s = Mth.lerp(r, 0.68F, 1) * Phones.now().size() * wide(r);
		pose.scale(s, s, s);
		pose.mulPose(Axis.ZP.rotation(angle()));
		device(pose, out, light);
		pose.popPose();
		return true;
	}

	/** Where the game itself holds a shield, from the shoulder. */
	private static void tie(PoseStack pose, HumanoidArm arm) {
		pose.mulPose(Axis.XP.rotationDegrees(-90));
		pose.mulPose(Axis.YP.rotationDegrees(180));
		pose.translate((arm == HumanoidArm.LEFT ? -1 : 1) / 16F, 2 / 16F, -10 / 16F);
	}

	private static boolean shield(Avatar who) {
		return who.getItemInHand(InteractionHand.OFF_HAND).is(Items.SHIELD);
	}

	/** What a player with the phone carries besides it: the shield tied to the arm, or the phone at the belt while the shield is up. */
	private record Extra(ItemStackRenderState item, boolean right, boolean belt) {}

	private static final RenderStateDataKey<Extra> EXTRA = RenderStateDataKey.create(() -> "resurgence_phone:extra");

	/** Puts the phone in the hand of who is using it. With the shield up the shield has the hand and the phone goes to the belt. */
	/** The screen on that phone; ours is drawn as it is, those of the friends as they sent it. */
	private record Glass(Screens.Glass theirs, float round, boolean right, boolean belt) {}

	private static final RenderStateDataKey<Glass> GLASS = RenderStateDataKey.create(() -> "resurgence_phone:glass");

	public static void carry(Avatar who, AvatarRenderState state, ItemModelResolver models) {
		state.setData(EXTRA, null);
		state.setData(GLASS, null);
		int using = using(who.getUUID());
		if (using == 0) return;
		boolean right = side(who) > 0, busy = who.isUsingItem() && who.getUsedItemHand() == InteractionHand.OFF_HAND;
		boolean mine = who == Minecraft.getInstance().player;
		Screens.Glass theirs = mine ? null : Screens.of(who.getUUID());
		// the camera cannot draw the picture it is drawing on
		if (theirs != null || mine && !Lens.rendering) {
			Phones.Model model = mine ? Phones.now() : Phones.of(THEIRS.getOrDefault(who.getUUID(), new Look("", 0, 0)).model);
			state.setData(GLASS, new Glass(theirs, model.fold() ? 0 : round(model) - EDGE, right, busy));
		}
		ItemDisplayContext context = right ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND : ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
		if (busy || shield(who)) {
			ItemStackRenderState item = new ItemStackRenderState();
			models.updateForLiving(item, busy ? model(who.getUUID()) : who.getItemInHand(InteractionHand.OFF_HAND), context, who);
			state.setData(EXTRA, new Extra(item, right, busy));
			if (busy) return;
		}
		models.updateForLiving(right ? state.rightHandItemState : state.leftHandItemState, model(who.getUUID()), context, who);
		HumanoidModel.ArmPose pose = using == 1 ? HumanoidModel.ArmPose.ITEM : HumanoidModel.ArmPose.BLOCK;
		if (right) state.rightArmPose = pose;
		else state.leftArmPose = pose;
	}

	public static void extra(ArmedEntityRenderState state, Object model, PoseStack pose, SubmitNodeCollector out, int light) {
		if (!(state instanceof AvatarRenderState who) || !(model instanceof PlayerModel body)) return;
		Extra extra = who.getData(EXTRA);
		if (extra != null) {
			pose.pushPose();
			place(who, body, pose, extra.right, extra.belt);
			extra.item.submit(pose, out, light, OverlayTexture.NO_OVERLAY, state.outlineColor);
			pose.popPose();
		}
		Glass glass = who.getData(GLASS);
		if (glass == null) return;
		pose.pushPose();
		place(who, body, pose, glass.right, glass.belt);
		// the same as in phone_hand.json, then to the front of the body: 57 by 110 parts, of which the glass has 53 by 106
		pose.translate(0, 3.5F / 16, -1 / 16F);
		pose.mulPose(Axis.XP.rotationDegrees(-10));
		pose.scale(0.55F, 0.55F, 0.55F);
		pose.translate(0, 0, 0.6F / 16 + 0.003F);
		pose.scale(0.5F / 0.57F, 1 / 1.1F, 1);
		if (glass.theirs == null) glass(pose, out, PhoneUi.MAIN, glass.round);
		else out.order(1).submitCustomGeometry(pose, RenderTypes.text(glass.theirs.texture()),
				(m, v) -> screen(m, v, -WIDTH / 2, HEIGHT / 2, WIDTH / 2, -HEIGHT / 2, 0, 0, 0, 1, 1, glass.round, glass.theirs.lie(), -1));
		pose.popPose();
	}

	/** To the hand, or to the belt. */
	private static void place(AvatarRenderState who, PlayerModel body, PoseStack pose, boolean right, boolean belt) {
		if (belt) {
			body.body.translateAndRotate(pose);
			pose.translate(right ? -0.29F : 0.29F, 0.72F, 0);
			pose.mulPose(Axis.YP.rotationDegrees(right ? 90 : -90));
			pose.mulPose(Axis.ZP.rotationDegrees(180));
			pose.scale(0.8F, 0.8F, 0.8F);
		} else {
			HumanoidArm arm = right ? HumanoidArm.RIGHT : HumanoidArm.LEFT;
			body.translateToHand(who, arm, pose);
			tie(pose, arm);
		}
	}

	private static void device(PoseStack pose, SubmitNodeCollector out, int light) {
		Phones.Model model = Phones.now();
		if (!model.fold()) {
			plate(pose, out, light, model, 0, 0.045F);
			glass(pose, out, PhoneUi.MAIN, round(model) - EDGE);
			return;
		}
		// two halves: the left one is behind the other and turns around the hinge when the phone is raised
		float thin = 0.024F, open = unfolded(), hinge = WIDTH / 2 + SEAM;
		pose.translate(open * WIDTH / 2, 0, 0);
		plate(pose, out, light, model, 1, thin);
		glass(pose, out, PhoneUi.MAIN, 0);
		if (open < 0.01F) return;
		pose.pushPose();
		pose.translate(-hinge, 0, -thin);
		pose.mulPose(Axis.YP.rotationDegrees(-180 * (1 - open)));
		pose.translate(-hinge, 0, thin);
		plate(pose, out, light, model, -1, thin);
		glass(pose, out, PhoneUi.SIDE, 0);
		pose.popPose();
	}

	private static float round(Phones.Model model) {
		return model.fold() ? 0.022F : (float) model.corner() * 0.0034F + 0.03F;
	}

	/** The body around one screen; on the side of the hinge, left for 1 and right for -1, there is no edge. */
	private static void plate(PoseStack pose, SubmitNodeCollector out, int light, Phones.Model model, int half, float deep) {
		float bw = (WIDTH + EDGE + (half == 0 ? EDGE : SEAM)) / 2, bh = HEIGHT / 2 + EDGE, round = round(model);
		boolean plain = Store.settings.back != 0 || Store.settings.frame != 0;
		int back = plain ? 0xFF000000 | model.back(Store.settings.back) : -1, frame = plain ? 0xFF000000 | model.frame(Store.settings.frame) : -1;
		pose.pushPose();
		pose.translate(half * (EDGE - SEAM) / 2, 0, 0);
		out.submitCustomGeometry(pose, RenderTypes.entityCutoutNoCull(model.texture(plain)), (m, v) -> body(m, v, light, bw, bh, round, deep, half >= 0, back, frame));
		pose.popPose();
	}

	/** The screen and the pictures behind it, cut round like the body so that no corner sticks out. */
	private static void glass(PoseStack pose, SubmitNodeCollector out, Ui ui, float round) {
		float w = WIDTH / 2, h = HEIGHT / 2;
		List<Ui.Quad> quads = ui.quads;
		boolean lie = ui.shownWide();
		int light = -1;
		for (int i = 0; i < quads.size(); i++) {
			Ui.Quad q = quads.get(i);
			float z = 0.0015F + i * 0.0002F;
			// on its side the picture begins at the top of the phone, and its upper edge is the right one
			float x0 = lie ? w - (q.y() + q.h()) / Ui.W * WIDTH : -w + q.x() / Ui.W * WIDTH, x1 = lie ? w - q.y() / Ui.W * WIDTH : -w + (q.x() + q.w()) / Ui.W * WIDTH;
			float y0 = h - (lie ? q.x() : q.y()) / Ui.H * HEIGHT, y1 = h - (lie ? q.x() + q.w() : q.y() + q.h()) / Ui.H * HEIGHT;
			out.order(1 + i).submitCustomGeometry(pose, RenderTypes.text(q.texture()),
					(m, v) -> screen(m, v, x0, y0, x1, y1, z, q.u0(), q.v0(), q.u1(), q.v1(), round, lie, light));
		}
		if (Fx.snows(ui, false)) snow(pose, out, false, lie, 0.0017F + quads.size() * 0.0002F, 1 + quads.size());
		if (ui.texture() != null) {
			float z = 0.002F + quads.size() * 0.0002F;
			out.order(2 + quads.size()).submitCustomGeometry(pose, RenderTypes.text(ui.texture()), (m, v) -> screen(m, v, -w, h, w, -h, z, 0, 0, 1, 1, round, lie, light));
		}
		if (Fx.snows(ui, true)) snow(pose, out, true, lie, 0.0023F + quads.size() * 0.0002F, 3 + quads.size());
	}

	private static void snow(PoseStack pose, SubmitNodeCollector out, boolean over, boolean lie, float z, int order) {
		float corner = Phones.now().fold() ? 0 : round(Phones.now()) - EDGE, unit = WIDTH / Ui.W;
		out.order(order).submitCustomGeometry(pose, RenderTypes.text(Fx.dot()), (m, v) -> Fx.flakes(over, lie ? Ui.H : Ui.W, lie ? Ui.W : Ui.H, (fx, fy, size, alpha) -> {
			float x = (float) (lie ? Ui.W / 2.0 - fy : fx - Ui.W / 2.0) * unit, y = (float) (Ui.H / 2.0 - (lie ? fx : fy)) * unit, s = (float) size * unit;
			// a flake that would stick out of the glass is not there
			if (Math.abs(y) + s > HEIGHT / 2 || Math.abs(x) + s > half(Math.abs(y) + s, corner)) return;
			int color = alpha << 24 | 0xFFFFFF, full = LightTexture.FULL_BRIGHT;
			v.addVertex(m, x - s, y - s, z).setColor(color).setUv(0, 1).setLight(full);
			v.addVertex(m, x + s, y - s, z).setColor(color).setUv(1, 1).setLight(full);
			v.addVertex(m, x + s, y + s, z).setColor(color).setUv(1, 0).setLight(full);
			v.addVertex(m, x - s, y + s, z).setColor(color).setUv(0, 0).setLight(full);
		}));
	}

	/** One picture in horizontal strips; near the top and the bottom they get narrower. */
	private static void screen(PoseStack.Pose m, VertexConsumer v, float x0, float y0, float x1, float y1, float z, float u0, float v0, float u1, float v1, float round, boolean lie, int light) {
		float[] ys = new float[2 * CURVE + 4];
		int n = 0;
		ys[n++] = y0;
		for (int i = 0; i <= 2 * CURVE + 1 && round > 0; i++) {
			double a = Math.PI / 2 * (i <= CURVE ? CURVE - i : i - CURVE - 1) / CURVE;
			float y = (HEIGHT / 2 - round + (float) Math.sin(a) * round) * (i <= CURVE ? 1 : -1);
			if (y < y0 - 1e-5F && y > y1 + 1e-5F) ys[n++] = y;
		}
		ys[n++] = y1;
		int full = LightTexture.FULL_BRIGHT;
		for (int i = 0; i + 1 < n; i++) {
			float top = ys[i], bottom = ys[i + 1], t = half(top, round), b = half(bottom, round);
			float tl = Math.clamp(x0, -t, t), tr = Math.clamp(x1, -t, t), bl = Math.clamp(x0, -b, b), br = Math.clamp(x1, -b, b);
			float wide = x1 - x0, at = (top - y0) / (y1 - y0), ab = (bottom - y0) / (y1 - y0);
			float[][] corners = {{bl, bottom, (bl - x0) / wide, ab}, {br, bottom, (br - x0) / wide, ab}, {tr, top, (tr - x0) / wide, at}, {tl, top, (tl - x0) / wide, at}};
			for (float[] c : corners) {
				float across = lie ? c[3] : c[2], down = lie ? 1 - c[2] : c[3];
				v.addVertex(m, c[0], c[1], z).setColor(light).setUv(u0 + (u1 - u0) * across, v0 + (v1 - v0) * down).setLight(full);
			}
		}
	}

	/** Pieces of a round corner. */
	private static final int CURVE = 10;

	/** Half of the width of the glass at this height. */
	private static float half(float y, float round) {
		float over = Math.min(round, Math.abs(y) - HEIGHT / 2 + round);
		return over <= 0 ? WIDTH / 2 : WIDTH / 2 - round + (float) Math.sqrt(round * round - over * over);
	}

	/** A plate with round corners. Texture: the front on the left half, the back on the right half, the frame in the middle. */
	private static void body(PoseStack.Pose m, VertexConsumer v, int light, float bw, float bh, float round, float deep, boolean keys, int back, int frame) {
		int steps = CURVE;
		// from the lower right corner up: each step gives a strip of the front and back and a piece of the frame on both sides
		float[] ys = new float[steps * 2 + 2], xs = new float[steps * 2 + 2];
		for (int i = 0; i <= steps; i++) {
			double a = Math.PI / 2 * i / steps;
			xs[i] = bw - round + (float) Math.sin(a) * round;
			ys[i] = -bh + round - (float) Math.cos(a) * round;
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
			color = back;
			vertex(m, v, light, 0, 0, -1, x0, y0, -deep, 0.53125F + l0, v0);
			vertex(m, v, light, 0, 0, -1, -x0, y0, -deep, 0.53125F + r0, v0);
			vertex(m, v, light, 0, 0, -1, -x1, y1, -deep, 0.53125F + r1, v1);
			vertex(m, v, light, 0, 0, -1, x1, y1, -deep, 0.53125F + l1, v1);
			color = frame;
			float nx = y1 - y0, ny = x0 - x1, n = (float) Math.sqrt(nx * nx + ny * ny);
			face(m, v, light, nx / n, ny / n, 0, x0, y0, 0, x0, y0, -deep, x1, y1, -deep, x1, y1, 0, a, v1, b, v0);
			face(m, v, light, -nx / n, ny / n, 0, -x0, y0, -deep, -x0, y0, 0, -x1, y1, 0, -x1, y1, -deep, a, v1, b, v0);
			color = -1;
		}
		color = frame;
		face(m, v, light, 0, 1, 0, -xs[0], bh, 0, xs[0], bh, 0, xs[0], bh, -deep, -xs[0], bh, -deep, a, 0, b, 0.1F);
		face(m, v, light, 0, -1, 0, -xs[0], -bh, -deep, xs[0], -bh, -deep, xs[0], -bh, 0, -xs[0], -bh, 0, a, 0.9F, b, 1);
		// the power and volume keys
		if (keys) {
			key(m, v, light, bw, 0.12F, 0.24F, deep);
			key(m, v, light, bw, 0.3F, 0.38F, deep);
		}
		color = -1;
	}

	/** Tint of the next faces. */
	private static int color = -1;

	private static void key(PoseStack.Pose m, VertexConsumer v, int light, float x, float y0, float y1, float deep) {
		float z0 = -deep * 0.7F, z1 = -deep * 0.3F, x1 = x + 0.007F, a = 0.485F, b = 0.515F;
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
		v.addVertex(m, x, y, z).setColor(color).setUv(u, w).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(m, nx, ny, nz);
	}
}
