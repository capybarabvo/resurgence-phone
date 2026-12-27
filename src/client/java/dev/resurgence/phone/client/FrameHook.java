package dev.resurgence.phone.client;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;

/** What the mod does around each frame. */
public final class FrameHook {
	private FrameHook() {}

	public static void before() {
		PhoneView.frame();
		PhoneUi.frame();
	}

	public static void after(GameRenderer renderer, DeltaTracker delta) {
		Lens.afterWorld(renderer, delta);
		CallClient.stream();
		Screens.send();
		Gif.tick();
		Video.capture();
	}
}
