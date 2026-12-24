package dev.resurgence.phone.client.mixin;

import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import dev.resurgence.phone.client.Lens;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
	/** Remembers the fog of the normal pass, so the phone camera can use the same. */
	@Inject(method = "render", at = @At("HEAD"))
	private void resurgence_phone$keepFog(GraphicsResourceAllocator allocator, DeltaTracker delta, boolean outline, CameraRenderState camera, Matrix4fc view,
			GpuBufferSlice fog, Vector4f fogColor, boolean sky, CallbackInfo ci) {
		if (Lens.rendering) return;
		Lens.fog = fog;
		Lens.fogColor = fogColor;
		Lens.sky = sky;
	}
}
