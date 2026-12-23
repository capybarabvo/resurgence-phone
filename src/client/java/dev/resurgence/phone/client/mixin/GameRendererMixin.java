package dev.resurgence.phone.client.mixin;

import dev.resurgence.phone.client.FrameHook;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
	@Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;renderLevel(Lnet/minecraft/client/DeltaTracker;)V"))
	private void resurgence_phone$before(DeltaTracker delta, boolean tick, CallbackInfo ci) {
		FrameHook.before();
	}

	// after the outline step, so the main picture is complete before the phone camera borrows the renderer
	@Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;doEntityOutline()V", shift = At.Shift.AFTER))
	private void resurgence_phone$after(DeltaTracker delta, boolean tick, CallbackInfo ci) {
		FrameHook.after((GameRenderer) (Object) this, delta);
	}
}
