package dev.resurgence.phone.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** Frees the mouse while the phone is raised and passes the input to it. Draws nothing itself. */
public final class PhoneScreen extends Screen {
	/** Button that is held down to look around, or -1. */
	private int held = -1;
	private boolean turning, closed;
	private final java.util.Set<Integer> down = new java.util.HashSet<>();
	private double travel, fromX, fromY;

	public PhoneScreen() {
		super(Component.translatable("item.resurgence_phone.phone"));
	}

	@Override
	public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
		// a window that was made an icon has no size
		if (!turning && minecraft.getWindow().getScreenWidth() > 0) move(minecraft.mouseHandler.xpos() / minecraft.getWindow().getScreenWidth(), minecraft.mouseHandler.ypos() / minecraft.getWindow().getScreenHeight());
	}

	@Override
	public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float delta) {}

	private static void move(double x, double y) {
		double[] at = PhoneView.toScreen(x * 2 - 1, 1 - y * 2);
		PhoneUi.mouse(at[0], at[1]);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
		if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
			move(event.x() / width, event.y() / height);
			if (PhoneUi.free()) hold(event.button());
			else PhoneUi.press();
		} else if (event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
			hold(event.button());
		}
		return true;
	}

	private void hold(int button) {
		if (held >= 0) return;
		held = button;
		travel = 0;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (held < 0 || event.button() != held || minecraft.player == null) return true;
		var window = minecraft.getWindow();
		dx *= (double) window.getScreenWidth() / window.getGuiScaledWidth();
		dy *= (double) window.getScreenHeight() / window.getGuiScaledHeight();
		travel += Math.hypot(dx, dy);
		if (!turning) {
			if (travel < 4) return true; // still a simple click
			turning = true;
			PhoneUi.hintSeen = true;
			fromX = minecraft.mouseHandler.xpos();
			fromY = minecraft.mouseHandler.ypos();
			InputConstants.grabOrReleaseMouse(window, GLFW.GLFW_CURSOR_DISABLED, fromX, fromY); // no window edge in the way
		}
		// same speed as the normal view, slower when the camera is zoomed in
		double s = minecraft.options.sensitivity().get() * 0.6 + 0.2;
		s = s * s * s * 8 / Math.max(1, Lens.wanted ? Lens.zoom : 1);
		minecraft.player.turn(dx * (minecraft.options.invertMouseX().get() ? -s : s), dy * (minecraft.options.invertMouseY().get() ? -s : s));
		return true;
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && held != event.button()) {
			move(event.x() / width, event.y() / height);
			PhoneUi.release();
		}
		if (event.button() != held) return true;
		boolean tap = !turning && held == GLFW.GLFW_MOUSE_BUTTON_RIGHT;
		letGo();
		if (tap && !GamesUi.cancel() && !PhoneUi.back()) away();
		return true;
	}

	private void away() {
		PhoneView.held = Video.on();
		onClose();
	}

	private void letGo() {
		if (turning) InputConstants.grabOrReleaseMouse(minecraft.getWindow(), GLFW.GLFW_CURSOR_NORMAL, fromX, fromY);
		turning = false;
		held = -1;
	}

	@Override
	public void removed() {
		if (!closed) PhoneView.held = true; // the game put another screen here, as when a world is loading
		letGo();
		PhoneUi.ui.down = false;
		PhoneUi.mouse(-50, -50);
	}

	@Override
	public boolean mouseScrolled(double x, double y, double dx, double dy) {
		PhoneUi.wheel(dy);
		return true;
	}

	/** A GIF dropped on the window while a conversation is open. */
	@Override
	public void onFilesDrop(java.util.List<java.nio.file.Path> files) {
		if (PhoneUi.app != PhoneUi.App.CHAT && PhoneUi.app != PhoneUi.App.GIFS) return;
		files.stream().filter(f -> f.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".gif")).findFirst().ifPresent(f -> {
			PhoneUi.go(PhoneUi.App.GIFS);
			Gif.bring(f);
		});
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (!PhoneUi.typing()) return false;
		PhoneUi.type(event.codepointAsString());
		return true;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.isEscape()) {
			PhoneView.held = Video.on();
			onClose();
			return true;
		}
		boolean again = !down.add(event.key());
		// where only numbers are typed, or nothing, the key turns the phone; in a text it is a letter
		if (PhoneClient.TURN.matches(event) && (!PhoneUi.typing() || PhoneUi.app == PhoneUi.App.DIAL || PhoneUi.app == PhoneUi.App.CODE && Account.kind == Account.PIN)) {
			if (!again) PhoneUi.turn();
			return true;
		}
		if (PhoneClient.LOUDER.matches(event) || PhoneClient.QUIETER.matches(event)) {
			PhoneUi.volume(PhoneClient.LOUDER.matches(event) ? 10 : -10);
			return true;
		}
		if (PhoneClient.NEXT.matches(event) && !PhoneUi.typing()) {
			if (!again) PhoneClient.next();
			return true;
		}
		if (PhoneUi.key(event.key(), again)) return true;
		if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
			PhoneUi.enter();
			return true;
		}
		if (PhoneUi.typing()) {
			if (event.key() == GLFW.GLFW_KEY_BACKSPACE) PhoneUi.erase();
			else if (event.isPaste()) PhoneUi.type(minecraft.keyboardHandler.getClipboard());
			return true;
		}
		if (event.key() == GLFW.GLFW_KEY_BACKSPACE) {
			if (!PhoneUi.back()) away();
			return true;
		}
		if (PhoneClient.LOWER.matches(event) || PhoneClient.HIGHER.matches(event)) {
			PhoneView.lower(PhoneClient.LOWER.matches(event) ? 1 : -1);
			return true;
		}
		if (PhoneClient.OPEN.matches(event)) {
			PhoneView.held = true; // down to the left hand, with the same app
			onClose();
			return true;
		}
		return true;
	}

	@Override
	public boolean keyReleased(KeyEvent event) {
		down.remove(event.key());
		return true;
	}

	@Override
	public void onClose() {
		closed = true;
		super.onClose();
		PhoneUi.lock();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
