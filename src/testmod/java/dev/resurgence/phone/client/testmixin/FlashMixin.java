package dev.resurgence.phone.client.testmixin;

import dev.resurgence.phone.client.Flash;
import dev.resurgence.phone.client.Side;
import dev.resurgence.phone.client.Strip;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class FlashMixin {
	@Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;updateDisplay(Lcom/mojang/blaze3d/TracyFrameCapture;)V"))
	private void resurgence_phone$measure(boolean tick, CallbackInfo ci) {
		Flash.frame();
		Strip.frame();
		Side.frame();
	}
}
