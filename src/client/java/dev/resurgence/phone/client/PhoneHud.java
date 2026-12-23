package dev.resurgence.phone.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.resurgence.phone.ResurgencePhone;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** The white card that slides in at the top of the window: calls while the phone is away, and notifications. */
final class PhoneHud {
	private PhoneHud() {}

	private static final int HIGH = 36, MAX = 300, SHARP = 4, PAD = 3, SLIDE = 220, STAY = 5000;
	private static final Identifier CARD = ResurgencePhone.id("card");

	/** What the picture of the card depends on; it is painted again only when this changes. */
	private record Look(int w, String icon, int color, boolean buttons) {}

	private static DynamicTexture texture;
	private static Look painted;
	private static PhoneUi.Note note;
	private static long since, callSince;

	static void notice(PhoneUi.Note n) {
		// a second message while the card is out changes the text, it does not slide in again
		long now = System.currentTimeMillis();
		since = note != null && now - since < STAY - SLIDE && now - since > SLIDE ? now - SLIDE : now;
		note = n;
	}

	/** The notification that can be seen now, or null. */
	static PhoneUi.Note current() {
		return note != null && System.currentTimeMillis() - since < STAY && !Store.settings.silent ? note : null;
	}

	static void clear() {
		note = null;
	}

	static void render(GuiGraphics g, DeltaTracker delta) {
		Minecraft mc = Minecraft.getInstance();
		boolean call = CallClient.state == CallClient.State.INCOMING || CallClient.active() && PhoneView.stowed;
		if (!call) callSince = 0;
		if (mc.player == null) return;
		if (PhoneView.open()) {
			note = null; // the phone shows it on its own screen
			return;
		}
		if (mc.options.hideGui) return;
		long now = System.currentTimeMillis();
		String key = PhoneClient.OPEN.getTranslatedKeyMessage().getString().toUpperCase(java.util.Locale.ROOT);
		if (call) {
			if (callSince == 0) callSince = now;
			boolean ringing = CallClient.state == CallClient.State.INCOMING;
			String body = ringing ? PhoneUi.tr(CallClient.video ? "hud.video" : "hud.voice") + " · " + PhoneUi.tr("hud.answer", key, PhoneClient.STOW.getTranslatedKeyMessage().getString().toUpperCase(java.util.Locale.ROOT))
					: CallClient.clock() + " · " + PhoneUi.tr("hud.back", key);
			card(g, mc.font, CallClient.name, body, CallClient.peer, "", 0, ringing, slide(now - callSince));
			return;
		}
		PhoneUi.Note n = current();
		if (n != null) card(g, mc.font, n.title(), n.body() + " · " + PhoneUi.tr("hud.open", key), n.who(), n.icon(), n.color(), false, Math.min(slide(now - since), slide(since + STAY - now)));
	}

	/** 0 out of the window, 1 in its place. */
	private static double slide(long ms) {
		double t = 1 - Math.clamp(ms / (double) SLIDE, 0, 1);
		return 1 - t * t * t;
	}

	private static void card(GuiGraphics g, Font font, String title, String body, UUID who, String icon, int color, boolean buttons, double in) {
		int side = buttons ? 72 : 14, room = Math.min(MAX, g.guiWidth() - 12) - 38 - side;
		Component name = Component.literal(cut(font, title, room - 10)).withStyle(ChatFormatting.BOLD);
		// the hint at the end stays; a long message is shortened before it
		int dot = body.lastIndexOf(" · ");
		String tail = buttons || dot < 0 ? "" : body.substring(dot), text = cut(font, body.substring(0, body.length() - tail.length()), room - font.width(tail)) + tail;
		int w = Math.max(buttons ? 216 : 170, 38 + side + Math.max(font.width(name), font.width(text)));
		w = Math.min(w, g.guiWidth() - 12);
		paint(new Look(w, who == null ? icon : "", who == null ? color : 0, buttons));
		int x = (g.guiWidth() - w) / 2, y = 6;
		g.pose().pushMatrix();
		g.pose().translate(0, (float) (-(HIGH + 12) * (1 - in)));
		if (who != null) {
			// the card has a round window here
			Store.Contact c = Store.contact(who);
			Identifier skin = Friends.skin(c == null || c.game == null ? new UUID(0, 0) : c.game).body().texturePath();
			g.blit(RenderPipelines.GUI_TEXTURED, skin, x + 6, y + 6, 8, 8, 24, 24, 8, 8, 64, 64);
			g.blit(RenderPipelines.GUI_TEXTURED, skin, x + 6, y + 6, 40, 8, 24, 24, 8, 8, 64, 64);
		}
		int tw = MAX + PAD * 2, th = HIGH + PAD * 2;
		g.blit(RenderPipelines.GUI_TEXTURED, CARD, x - PAD, y - PAD, 0, 0, w + PAD * 2, th, (w + PAD * 2) * SHARP, th * SHARP, tw * SHARP, th * SHARP);
		g.drawString(font, name, x + 37, y + 9, 0xFF16171B, false);
		g.drawString(font, text, x + 37, y + 20, 0xFF6A6D76, false);
		g.pose().popMatrix();
	}

	private static String cut(Font font, String s, int room) {
		return font.width(s) <= room ? s : font.plainSubstrByWidth(s, Math.max(10, room - font.width("..."))) + "...";
	}

	private static void paint(Look look) {
		if (look.equals(painted)) return;
		painted = look;
		int tw = (MAX + PAD * 2) * SHARP, th = (HIGH + PAD * 2) * SHARP;
		BufferedImage img = new BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB);
		Graphics2D p = img.createGraphics();
		p.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		p.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		p.scale(SHARP, SHARP);
		p.translate(PAD, PAD);
		for (int i = 3; i > 0; i--) {
			p.setColor(new Color(0, 0, 0, 16));
			p.fill(new RoundRectangle2D.Double(-i, -i + 0.8, look.w + i * 2, HIGH + i * 2, HIGH + i * 2, HIGH + i * 2));
		}
		p.setColor(new Color(0xFFFDFDFE, true));
		p.fill(new RoundRectangle2D.Double(0, 0, look.w, HIGH, HIGH, HIGH));
		Ellipse2D face = new Ellipse2D.Double(6, 6, 24, 24);
		if (look.icon.isEmpty()) {
			p.setComposite(AlphaComposite.Clear);
			p.fill(face);
			p.setComposite(AlphaComposite.SrcOver);
		} else {
			p.setColor(new Color(look.color, true));
			p.fill(face);
			p.setColor(Color.WHITE);
			p.fill(Icons.at(look.icon, 18, 18, 14));
		}
		if (look.buttons) {
			String[] icons = {"hang", "call"};
			int[] colors = {0xFFF0261C, 0xFF20C040};
			for (int i = 0; i < 2; i++) {
				double cx = look.w - 49 + i * 31;
				p.setColor(new Color(colors[i], true));
				p.fill(new Ellipse2D.Double(cx - 12, 6, 24, 24));
				p.setColor(Color.WHITE);
				p.fill(Icons.at(icons[i], cx, 18, 13));
			}
		}
		p.dispose();
		if (texture == null) {
			texture = new Card(tw, th);
			Minecraft.getInstance().getTextureManager().register(CARD, texture);
		}
		Pictures.copy(img, texture.getPixels(), false);
		texture.upload();
	}

	private static final class Card extends DynamicTexture {
		Card(int w, int h) {
			super(() -> "Resurgence Phone card", new NativeImage(w, h, false));
			sampler = com.mojang.blaze3d.systems.RenderSystem.getSamplerCache().getClampToEdge(com.mojang.blaze3d.textures.FilterMode.LINEAR);
		}
	}
}
