package dev.resurgence.phone.client.mixin;

import dev.resurgence.phone.client.PhoneView;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Shows the phone in the hand of players (this one and connected friends) who are using it. */
@Mixin(AvatarRenderer.class)
abstract class AvatarRendererMixin extends LivingEntityRenderer {
	private AvatarRendererMixin() {
		super(null, null, 0);
	}

	@Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V", at = @At("TAIL"))
	private void resurgence_phone$phone(Avatar avatar, AvatarRenderState state, float partial, CallbackInfo ci) {
		if (PhoneView.selfie(avatar, state, partial)) return;
		int using = PhoneView.using(avatar.getUUID());
		boolean shield = avatar.isUsingItem() && avatar.getUsedItemHand() == net.minecraft.world.InteractionHand.OFF_HAND;
		if (using == 0 || using == 1 && shield) return;
		boolean right = avatar.getMainArm() != HumanoidArm.RIGHT;
		HumanoidModel.ArmPose pose = using == 1 ? HumanoidModel.ArmPose.ITEM : HumanoidModel.ArmPose.BLOCK;
		this.itemModelResolver.updateForLiving(right ? state.rightHandItemState : state.leftHandItemState, PhoneView.model(avatar.getUUID()),
				right ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND : ItemDisplayContext.THIRD_PERSON_LEFT_HAND, avatar);
		if (right) state.rightArmPose = pose;
		else state.leftArmPose = pose;
	}
}
