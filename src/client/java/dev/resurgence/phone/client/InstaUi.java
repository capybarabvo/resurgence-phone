package dev.resurgence.phone.client;

import static dev.resurgence.phone.client.PhoneUi.*;

import java.awt.image.BufferedImage;
import java.util.List;
import net.minecraft.client.Minecraft;

/** The screens of Instacraft. */
final class InstaUi {
	private InstaUi() {}

	private static final int PINK = 0xFFE0487E;
	private static String open = "", profile = "";
	static String draft = "";
	private static boolean leaveAsked;
	private static String deleteAsked = "";

	static void feed() {
		title("Instacraft", true);
		if (!Insta.joined()) {
			setup();
			return;
		}
		if (ui.roundButton("plus", 120, 30, 9, PINK, WHITE)) {
			choose();
			return;
		}
		if (ui.roundButton("person", 145, 30, 9, PANEL, accent())) {
			profile = Insta.me();
			go(App.IPROFILE);
			return;
		}
		double top = 43;
		if (Insta.tried && !Insta.reachable) {
			ui.rect(0, 43, 160, 13, 0xFFB0661E);
			ui.center(ui.trim(tr("insta.off"), 154, 2), 80, 47, 2, WHITE);
			top = 56;
		}
		if (Insta.feed.isEmpty()) {
			empty(Insta.state.unreadable > 0 ? "insta.wrong_group" : "insta.none");
			return;
		}
		double total = 4;
		for (Insta.Post p : Insta.feed) total += height(p);
		double y = list(top, 298, total);
		for (Insta.Post p : Insta.feed) {
			double h = height(p);
			if (y + h > top && y < 298) {
				if (card(p, y)) return;
			}
			y += h;
		}
	}

	private static List<String> caption(Insta.Post p) {
		return p.event.text.isEmpty() ? List.of() : ui.wrap(p.event.text, 142, 2);
	}

	private static double height(Insta.Post p) {
		return 22 + 170 + 20 + caption(p).size() * 8 + 12;
	}

	/** Returns true when it opened another screen. */
	private static boolean card(Insta.Post p, double y) {
		boolean mine = p.event.author.equals(Insta.me());
		face(p.event.game, 8, y + 3, 15);
		ui.text(ui.trim(Insta.nameOf(p.event), 84, 3), 28, y + 7, 3, INK);
		ui.right(p.event.waiting ? tr("insta.waiting") : when(p.event.time), 152, y + 8, 2, DIM);
		if (ui.clicked(6, y, 110, 21)) {
			ui.unclip();
			profile = p.event.author;
			go(App.IPROFILE);
			return true;
		}
		BufferedImage img = Insta.photo(p);
		ui.rect(0, y + 22, 160, 170, FIELD);
		if (img != null) ui.picture(img, 0, y + 22, 160, 170);
		else ui.icon("insta", 80, y + 107, 5, DIM);
		double a = y + 202;
		boolean liked = p.likes.contains(Insta.me());
		ui.icon("heart", 15, a, 3, liked ? PINK : INK);
		ui.text("" + p.likes.size(), 23, a - 2.5, 2, INK);
		if (ui.clicked(6, a - 9, 34, 18)) Insta.like(p);
		ui.icon("message", 51, a, 3, INK);
		ui.text("" + p.comments.size(), 59, a - 2.5, 2, INK);
		boolean comments = ui.clicked(42, a - 9, 34, 18);
		if (mine) {
			ui.icon("trash", 146, a, 3, deleteAsked.equals(p.event.id) ? RED : DIM);
			if (ui.clicked(136, a - 9, 20, 18)) {
				if (deleteAsked.equals(p.event.id)) Insta.delete(p);
				else toast(tr("press_again"));
				deleteAsked = p.event.id;
			}
		}
		double t = y + 212;
		for (String s : caption(p)) {
			ui.text(s, 9, t, 2, INK);
			t += 8;
		}
		ui.rect(8, t + 5, 144, 0.4, LINE);
		if (comments) {
			ui.unclip();
			open = p.event.id;
			go(App.ICOMMENTS);
		}
		return comments;
	}

	private static void setup() {
		ui.icon("insta", 80, 78, 8, PINK);
		double y = 108;
		for (String s : ui.wrap(tr("insta.setup"), 140, 2)) {
			ui.center(s, 80, y, 2, INK);
			y += 9;
		}
		if (button(tr("insta.create"), 80, 214, 120, PINK)) {
			Insta.create();
			Minecraft.getInstance().keyboardHandler.setClipboard(Insta.invite());
			toast(tr("insta.created"));
		} else if (button(tr("insta.paste"), 80, 238, 120, accent())) {
			if (Insta.join(Minecraft.getInstance().keyboardHandler.getClipboard())) toast(tr("insta.joined"));
			else toast(tr("insta.bad_invite"));
		}
	}

	private static void choose() {
		pickForChat = false;
		pickForInsta = true;
		go(App.ALBUM);
	}

	static void compose(String photo) {
		title(tr("insta.new"), true);
		BufferedImage img = Store.photo(photo);
		if (img == null) {
			empty("photo_loading");
			return;
		}
		ui.picture(img, 35, 50, 90, 120);
		ui.round(8, 180, 144, 62, 6, FIELD);
		List<String> lines = ui.wrap(draft, 132, 2);
		for (int i = Math.max(0, lines.size() - 6); i < lines.size(); i++) ui.text(lines.get(i), 14, 185 + (i - Math.max(0, lines.size() - 6)) * 9, 2, INK);
		if (draft.isEmpty()) ui.text(tr("insta.caption"), 14, 185, 2, DIM);
		if (button(tr("insta.publish"), 80, 266, 100, PINK)) publish(photo);
	}

	static void publish(String photo) {
		BufferedImage img = Store.photo(photo);
		if (img == null) return;
		if (!Insta.publish(img, draft.strip())) {
			toast(tr("send_failed"));
			return;
		}
		draft = "";
		go(App.INSTA);
		toast(tr(Insta.reachable ? "insta.published" : "insta.later"));
	}

	static void comments() {
		Insta.Post p = Insta.posts.get(open);
		if (p == null) {
			go(App.INSTA);
			return;
		}
		title(tr("insta.comments"), true);
		double total = 128 + (p.comments.isEmpty() ? 20 : 0);
		for (Insta.Event e : p.comments) total += ui.wrap(e.text, 112, 2).size() * 8 + 20;
		double y = list(43, 268, total);
		BufferedImage img = Insta.photo(p);
		if (img != null) ui.picture(img, 0, y, 160, 122);
		y += 124;
		if (p.comments.isEmpty()) ui.center(tr("insta.no_comments"), 80, y + 8, 2, DIM);
		for (Insta.Event e : p.comments) {
			List<String> lines = ui.wrap(e.text, 112, 2);
			double h = lines.size() * 8 + 20;
			if (y + h > 43 && y < 268) {
				face(e.game, 9, y + 5, 14);
				ui.text(ui.trim(Insta.nameOf(e), 80, 2), 30, y + 5, 2, accent());
				ui.right(when(e.time), 152, y + 5, 2, DIM);
				for (int i = 0; i < lines.size(); i++) ui.text(lines.get(i), 30, y + 13 + i * 8, 2, INK);
			}
			y += h;
		}
		ui.unclip();
		ui.rect(0, 270, 160, 50, BASE);
		ui.round(8, 277, 124, 16, 8, FIELD);
		String shown = draft;
		while (ui.width(shown, 2) > 112) shown = shown.substring(shown.offsetByCodePoints(0, 1));
		ui.text(draft.isEmpty() ? tr("write") : shown, 14, 282, 2, draft.isEmpty() ? DIM : INK);
		if (ui.roundButton("send", 145, 285, 10, PINK, WHITE)) sendComment();
	}

	static void sendComment() {
		Insta.Post p = Insta.posts.get(open);
		if (p == null || draft.isBlank()) return;
		Insta.comment(p, draft.strip());
		draft = "";
	}

	static void profile() {
		boolean mine = profile.equals(Insta.me());
		List<Insta.Post> all = Insta.feed.stream().filter(p -> p.event.author.equals(profile)).toList();
		Minecraft mc = Minecraft.getInstance();
		title(mine ? mc.getUser().getName() : all.isEmpty() ? "?" : Insta.nameOf(all.getFirst().event), true);
		if (mine || !all.isEmpty()) face(mine ? mc.getUser().getProfileId() : all.getFirst().event.game, 10, 50, 28);
		int likes = all.stream().mapToInt(p -> p.likes.size()).sum();
		ui.text(tr("insta.posts", all.size()), 48, 54, 2, INK);
		ui.text(tr("insta.likes", likes), 48, 66, 2, INK);
		double top = 86;
		if (mine) {
			if (button(tr("insta.invite"), 48, 93, 80, FIELD)) {
				mc.keyboardHandler.setClipboard(Insta.invite());
				toast(tr("insta.invite_copied"));
			}
			if (button(tr(leaveAsked ? "insta.sure" : "insta.leave"), 126, 93, 60, leaveAsked ? RED : FIELD)) {
				if (leaveAsked) {
					Insta.leave();
					leaveAsked = false;
					go(App.INSTA);
					return;
				}
				leaveAsked = true;
			}
			top = 106;
		}
		double y0 = list(top, 298, (all.size() + 2) / 3 * 53 + 4);
		for (int i = 0; i < all.size(); i++) {
			double x = 2 + i % 3 * 52.5, y = y0 + 3 + i / 3 * 53;
			if (y < top - 53 || y > 298) continue;
			ui.rect(x, y, 51, 51, FIELD);
			BufferedImage img = Insta.photo(all.get(i));
			if (img != null) ui.picture(img, x, y, 51, 51);
			if (ui.clicked(x, y, 51, 51)) {
				ui.unclip();
				open = all.get(i).event.id;
				go(App.ICOMMENTS);
				return;
			}
		}
	}

	static void reset() {
		leaveAsked = false;
		deleteAsked = "";
	}
}
