package dev.resurgence.phone.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.resurgence.phone.ResurgencePhone;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

public final class PhoneClient implements ClientModInitializer {
	private static final KeyMapping.Category KEYS = KeyMapping.Category.register(ResurgencePhone.id("keys"));
	static final KeyMapping OPEN = new KeyMapping("key.resurgence_phone.open", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, KEYS);
	static final KeyMapping STOW = new KeyMapping("key.resurgence_phone.stow", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, KEYS);
	static final KeyMapping LOWER = new KeyMapping("key.resurgence_phone.lower", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_DOWN, KEYS);
	static final KeyMapping HIGHER = new KeyMapping("key.resurgence_phone.higher", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UP, KEYS);

	static final KeyMapping TURN = new KeyMapping("key.resurgence_phone.turn", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_H, KEYS);
	static final KeyMapping LOUDER = new KeyMapping("key.resurgence_phone.louder", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_PAGE_UP, KEYS);
	static final KeyMapping QUIETER = new KeyMapping("key.resurgence_phone.quieter", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_PAGE_DOWN, KEYS);

	/** The next short, or the next song. */
	static final KeyMapping NEXT = new KeyMapping("key.resurgence_phone.next", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_END, KEYS);

	private static boolean started, reminded;

	@Override
	public void onInitializeClient() {
		SmoothFont.use("");
		KeyBindingHelper.registerKeyBinding(OPEN);
		KeyBindingHelper.registerKeyBinding(STOW);
		KeyBindingHelper.registerKeyBinding(LOWER);
		KeyBindingHelper.registerKeyBinding(HIGHER);
		KeyBindingHelper.registerKeyBinding(TURN);
		KeyBindingHelper.registerKeyBinding(LOUDER);
		KeyBindingHelper.registerKeyBinding(QUIETER);
		KeyBindingHelper.registerKeyBinding(NEXT);
		HudElementRegistry.addLast(ResurgencePhone.id("strip"), PhoneHud::render);

		ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> {
			// the phone stays in the hand with what it shows; only the camera begins again in the new world
			Video.stop();
			Lens.reset();
		});
		ScreenEvents.AFTER_INIT.register((mc, screen, w, h) -> ScreenEvents.afterRender(screen).register((s, g, x, y, delta) -> PhoneView.whileLoading(g)));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> mc.execute(PhoneClient::clear));
		ClientLifecycleEvents.CLIENT_STARTED.register(mc -> {
			// only now the game knows who plays
			Store.loadSettings();
			if (!Store.settings.font.isEmpty()) SmoothFont.use(Store.settings.font);
			Store.openBook();
			Games.load();
			Vault.load();
			Insta.load();
			Account.load();
			started = true;
		});
		ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> {
			Video.finish();
			Tube.stop();
			Tunes.PAGE.stop();
			Craftware.PAGE.stop();
			Ai.stop();
			Link.bye();
		});
		ClientTickEvents.END_CLIENT_TICK.register(PhoneClient::tick);
	}

	private static void clear() {
		CallClient.hangup();
		Video.stop();
		PhoneView.stowed = false;
		Lens.reset();
	}

	/** From the pocket to the left hand, and from there up to the eyes. A call or a notification opens it at once. */
	static void take() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.screen != null) return;
		if (PhoneView.out() || CallClient.state == CallClient.State.INCOMING || PhoneHud.current() != null) {
			open();
			return;
		}
		PhoneView.stowed = false;
		PhoneView.held = true;
		if (Store.settings.handHints < 4) {
			Store.settings.handHints++;
			Store.saveSettings();
			mc.gui.setOverlayMessage(net.minecraft.network.chat.Component.literal(PhoneUi.tr("hint.hand", name(OPEN), name(STOW))), false);
		}
	}

	/** Back to the pocket; a video that is being recorded ends and is saved. */
	static void stow() {
		if (CallClient.state == CallClient.State.INCOMING) {
			CallClient.hangup();
			return;
		}
		boolean out = PhoneView.out();
		if (!out && !CallClient.active()) return;
		Video.stop();
		PhoneView.held = false;
		PhoneView.stowed = out && CallClient.active();
		PhoneUi.lock();
	}

	static String name(KeyMapping key) {
		return key.getTranslatedKeyMessage().getString().toUpperCase(java.util.Locale.ROOT);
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

	/** The key for the next one: the short on the screen, or else the song. */
	static void next() {
		if (!(PhoneUi.app == PhoneUi.App.TUBE && PhoneView.out() && Tube.next(1))) Tunes.next();
	}

	private static void tick(Minecraft mc) {
		if (!started) return;
		Tunes.PAGE.tick();
		Craftware.PAGE.tick();
		Ai.tick();
		Account.tick();
		if (!Account.open && !reminded && mc.player != null && mc.screen == null && mc.player.tickCount > 100) {
			reminded = true;
			mc.gui.setOverlayMessage(net.minecraft.network.chat.Component.literal(PhoneUi.tr("code.remind", name(OPEN))), false);
		}
		while (OPEN.consumeClick()) take();
		while (STOW.consumeClick()) stow();
		while (LOWER.consumeClick()) PhoneView.lower(1);
		while (HIGHER.consumeClick()) PhoneView.lower(-1);
		while (NEXT.consumeClick()) next();
		while (TURN.consumeClick()) if (PhoneView.out()) PhoneUi.turn();
		while (LOUDER.consumeClick()) if (PhoneView.out()) PhoneUi.volume(10);
		while (QUIETER.consumeClick()) if (PhoneView.out()) PhoneUi.volume(-10);
		PhoneView.tick();
		Friends.tick();
		Games.tick();
		Insta.tick();
		Updates.tick();
		PackGuard.tick(mc);
		if (mc.player == null) {
			Tube.tick(); // no picture of the game calls it now
			return;
		}
		CallClient.tick();
		CallClient.unblock();
	}
}
