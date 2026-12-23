package dev.resurgence.phone.client.mixin;

import dev.resurgence.phone.client.PhoneView;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Selfies: the arm reaches for the camera. Also moves the sleeves of the armor, which use the same model class. */
@Mixin(HumanoidModel.class)
abstract class HumanoidModelMixin {
	@Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/HumanoidRenderState;)V", at = @At("TAIL"))
	private void resurgence_phone$reach(HumanoidRenderState state, CallbackInfo ci) {
		PhoneView.reach((HumanoidModel<?>) (Object) this, state);
	}
}
