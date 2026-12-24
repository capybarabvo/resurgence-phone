package dev.resurgence.phone.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.resurgence.phone.client.PhoneView;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A player with the phone in hand has the shield on the arm, and the phone at the belt when the shield goes up. */
@Mixin(ItemInHandLayer.class)
abstract class ItemInHandLayerMixin {
	@Inject(method = "submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/client/renderer/entity/state/ArmedEntityRenderState;FF)V", at = @At("TAIL"))
	private void resurgence_phone$extra(PoseStack pose, SubmitNodeCollector out, int light, ArmedEntityRenderState state, float yaw, float pitch, CallbackInfo ci) {
		PhoneView.extra(state, ((RenderLayer<?, ?>) (Object) this).getParentModel(), pose, out, light);
	}
}
