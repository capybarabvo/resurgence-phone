package dev.resurgence.phone.client.mixin;

import dev.resurgence.phone.client.PhoneScreen;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hides the hotbar, the crosshair and the chat while the phone is raised: they would cover its screen. */
@Mixin(Hud.class)
abstract class GuiMixin {
	@Inject(method = {"extractHotbarAndDecorations", "extractCrosshair", "extractChat"}, at = @At("HEAD"), cancellable = true)
	private void resurgence_phone$hide(GuiGraphicsExtractor graphics, DeltaTracker delta, CallbackInfo ci) {
		if (Minecraft.getInstance().gui.screen() instanceof PhoneScreen) ci.cancel();
	}
}
