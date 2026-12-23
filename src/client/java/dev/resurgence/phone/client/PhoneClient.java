package dev.resurgence.phone.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.resurgence.phone.ResurgencePhone;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

public final class PhoneClient implements ClientModInitializer {
	private static final KeyMapping.Category KEYS = KeyMapping.Category.register(ResurgencePhone.id("keys"));
	static final KeyMapping OPEN = new KeyMapping("key.resurgence_phone.open", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, KEYS);
	static final KeyMapping STOW = new KeyMapping("key.resurgence_phone.stow", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, KEYS);

	@Override
	public void onInitializeClient() {
		Store.loadSettings();
		Store.openBook();
		Games.load();
		SmoothFont.prepare();
		Vault.load();
		Insta.load();
		KeyBindingHelper.registerKeyBinding(OPEN);
		KeyBindingHelper.registerKeyBinding(STOW);
		HudElementRegistry.addLast(ResurgencePhone.id("strip"), PhoneHud::render);

		ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> {
			// also after a change of server inside a network: a call goes on
			PhoneView.reset();
			Lens.reset();
			PhoneUi.newWorld();
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> mc.execute(PhoneClient::clear));
		ClientLifecycleEvents.CLIENT_STARTED.register(mc -> Friends.start());
		ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> Link.bye());
		ClientTickEvents.END_CLIENT_TICK.register(PhoneClient::tick);
	}

	private static void clear() {
		CallClient.hangup();
		PhoneView.reset();
		Lens.reset();
	}

	static void open() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.screen != null) return;
		PhoneUi.Note seen = PhoneHud.current();
		// a finger already on its way to the key must not answer a call that has just come in
		boolean answer = CallClient.state == CallClient.State.INCOMING && CallClient.ringing() > 700;
		PhoneView.stowed = false;
		if (CallClient.active()) PhoneUi.showCall();
		mc.setScreen(new PhoneScreen());
		if (answer) CallClient.accept();
		else if (!CallClient.active() && seen != null) PhoneUi.follow(seen);
	}

	private static void tick(Minecraft mc) {
		while (OPEN.consumeClick()) open();
		while (STOW.consumeClick()) if (CallClient.state == CallClient.State.INCOMING) CallClient.hangup();
		else if (CallClient.active()) PhoneView.stowed = !PhoneView.stowed;
		PhoneView.tick();
		Insta.tick();
		if (mc.player == null) return;
		CallClient.tick();
		CallClient.unblock();
	}
}
