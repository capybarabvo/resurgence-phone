package dev.resurgence.phone.client;

import static dev.resurgence.phone.client.PhoneUi.*;

import java.awt.image.BufferedImage;
import java.util.List;
import net.minecraft.client.Minecraft;

/** The screens of Instacraft. */
final class InstaUi {
	private InstaUi() {}

	private static final int PINK = 0xFFE0487E, BOTTOM = 280;
	private static final long STORY = 5_000;
	private static String open = "", profile = "";
	static String draft = "";
	/** The next picture goes in the story instead of the posts. */
	static boolean asStory;
	private static boolean onlyFollowed;
	private static String deleteAsked = "";
	/** The post whose video is on the screen, and if its file has been opened. */
	private static String playing = "";
	private static boolean opened;
	private static int reel, storyShift;
	/** The stories on the screen: whose, which one, and since when. */
	private static String teller = "";
	private static int tale;
	private static long taleSince;

	static void feed() {
		ui.icon("plus", 14, 29, 4, INK);
		if (ui.clicked(4, 18, 22, 22)) {
			choose(false);
			return;
		}
		String name = tr(onlyFollowed ? "insta.followed" : "insta.for_you");
		double w = ui.width(name, 4), mid = ui.w / 2 - 4, r = ui.w - 160;
		ui.center(name, mid, 25, 4, INK);
		ui.icon("down", mid + w / 2 + 7, 30, 1.8, INK);
		if (ui.clicked(mid - w / 2 - 6, 18, w + 26, 22)) {
			onlyFollowed = !onlyFollowed;
			scroll = 0;
		}
		ui.icon("heart", r + 146, 29, 4, INK);
		List<Insta.Event> fresh = Insta.activity().stream().filter(e -> e.time > Insta.state.activity).toList();
		if (ui.clicked(r + 135, 18, 22, 22)) {
			go(App.IACTIVITY);
			return;
		}
		double top = 43;
		if (Insta.tried && !Insta.reachable) {
			ui.rect(ui.left, 43, ui.full, 13, 0xFFB0661E);
			ui.center(ui.trim(tr("insta.off"), ui.w - 6, 2), ui.w / 2, 47, 2, WHITE);
			top = 56;
		}
		List<Insta.Post> all = Insta.feed.stream().filter(p -> !onlyFollowed || p.event.author.equals(Insta.me()) || Insta.follows(p.event.author)).toList();
		double total = 56;
		for (Insta.Post p : all) total += height(p);
		double y = list(top, BOTTOM, total);
		if (y + 52 > top && stories(y)) return;
		y += 52;
		if (all.isEmpty()) ui.center(ui.trim(tr(onlyFollowed ? "insta.none_followed" : "insta.none"), 150, 2), ui.w / 2, ui.lie ? 115 : 160, 2, DIM);
		for (Insta.Post p : all) {
			double h = height(p);
			if (y + h > top && y < BOTTOM) {
				if (card(p, y)) return;
			} else if (p.event.id.equals(playing)) {
				stop(); // out of sight
			}
			y += h;
		}
		ui.unclip();
		if (!fresh.isEmpty()) bubble(fresh);
		nav(0);
	}

	/** What is new, under the heart. */
	private static void bubble(List<Insta.Event> fresh) {
		int fans = (int) fresh.stream().filter(e -> e.kind.equals("follow")).count(), rest = fresh.size() - fans;
		double r = ui.w - 160, w = (rest > 0 ? 17 : 0) + (fans > 0 ? 17 : 0) + 4, x = r + 154 - w;
		ui.poly(0xFFFF3347, r + 142, 44, r + 146, 39.5, r + 150, 44);
		ui.round(x, 43.5, w, 14, 7, 0xFFFF3347);
		if (rest > 0) {
			ui.icon("heart", x + 8, 50.5, 2.2, WHITE);
			ui.text("" + Math.min(rest, 99), x + 13, 48, 2, WHITE);
			x += 17;
		}
		if (fans > 0) {
			ui.icon("person", x + 8, 50.5, 2.2, WHITE);
			ui.text("" + Math.min(fans, 99), x + 13, 48, 2, WHITE);
		}
	}

	/** The row at the bottom of the main screens. */
	private static void nav(int here) {
		double top = low(BOTTOM), step = ui.w / 5;
		ui.rect(ui.left, top, ui.full, 40, here == 1 ? 0xFF000000 : BASE);
		ui.rect(ui.left, top, ui.full, 0.4, LINE);
		String[] icons = {"home", "reels", "send", "search"};
		App[] to = {App.INSTA, App.IREELS, App.MESSAGES, App.ISEARCH, App.IPROFILE};
		int ink = here == 1 ? WHITE : INK;
		if (here < 4) ui.round((here + 0.5) * step - 11.5, top + 2, 23, 17, 8.5, here == 1 ? 0x40FFFFFF : FIELD);
		for (int i = 0; i < 5; i++) {
			double x = (i + 0.5) * step;
			if (i < 4) ui.icon(icons[i], x, top + 10.5, 3.2, ink);
			else {
				if (here == 4) ui.round(x - 8, top + 2.5, 16, 16, 3, ink);
				face(Minecraft.getInstance().getUser().getProfileId(), x - 6.5, top + 4, 13);
			}
			if (i == 2 && unread() > 0) {
				ui.disc(x + 7, top + 4.5, 4.4, RED);
				ui.center(unread() > 9 ? "9+" : "" + unread(), x + 7, top + 2.4, 1.8, WHITE);
			}
			if (i != here && ui.clicked(x - step / 2, top, step, ui.lie ? 18.5 : 22)) {
				if (i == 4) profile = Insta.me();
				draft = "";
				go(to[i]);
				return;
			}
		}
	}

	/** The round pictures above the posts. Returns true when it opened another screen. */
	private static boolean stories(double y) {
		String me = Insta.me();
		List<String> who = new java.util.ArrayList<>(Insta.stories.keySet());
		who.remove(me);
		who.sort(java.util.Comparator.comparing(Insta.state.seen.isEmpty() ? a -> false : InstaUi::allSeen)); // the new ones first
		int room = ui.lie ? 7 : 3;
		storyShift = Math.clamp(storyShift, 0, Math.max(0, who.size() - room));
		boolean mine = Insta.stories.containsKey(me);
		circle(me, 21, y, Minecraft.getInstance().getUser().getProfileId(), tr("insta.your_story"));
		ui.disc(32, y + 29, 5.4, BASE);
		ui.disc(32, y + 29, 4.4, mine ? accent() : INK);
		ui.icon("plus", 32, y + 29, 1.7, mine ? WHITE : BASE);
		boolean add = ui.clicked(26, y + 23, 13, 13), tap = ui.clicked(3, y, 37, 48);
		if (add || tap && !mine) {
			ui.unclip();
			choose(true);
			return true;
		}
		if (tap) {
			tell(me);
			return true;
		}
		for (int i = 0; i < Math.min(room, who.size() - storyShift); i++) {
			String author = who.get(storyShift + i);
			Insta.Event e = Insta.stories.get(author).getFirst().event;
			double x = 60 + i * 39;
			circle(author, x, y, e.game, Insta.nameOf(e));
			if (ui.clicked(x - 18, y, 36, 48)) {
				tell(author);
				return true;
			}
		}
		if (storyShift + room < who.size() && ui.roundButton("right", ui.w - 7, y + 18, 5, PANEL, INK)) storyShift++;
		if (storyShift > 0 && ui.roundButton("back", 42, y + 18, 5, PANEL, INK)) storyShift--;
		return false;
	}

	private static boolean allSeen(String author) {
		return Insta.stories.getOrDefault(author, List.of()).stream().allMatch(p -> Insta.state.seen.contains(p.event.id));
	}

	/** The last story in a circle, or the face of the player. */
	private static void circle(String author, double x, double y, java.util.UUID game, String name) {
		List<Insta.Post> told = Insta.stories.get(author);
		if (told != null) {
			if (allSeen(author)) ui.ring(x, y + 19, 16.4, 0.8, DIM);
			else ui.glow(x, y + 19, 16.4, 1.7);
		}
		BufferedImage img = told == null ? null : Insta.photo(told.getLast());
		if (img != null) {
			int side = Math.min(img.getWidth(), img.getHeight());
			ui.cut(img, (img.getWidth() - side) / 2, (img.getHeight() - side) / 2, side, side, x - 14, y + 5, 28, 28, 14);
		} else {
			ui.disc(x, y + 19, 14, FIELD);
			face(game, x - 8.5, y + 10.5, 17);
		}
		ui.center(ui.trim(name, 36, 2), x, y + 39.5, 2, INK);
	}

	private static List<String> caption(Insta.Post p) {
		return p.event.text.isEmpty() ? List.of() : ui.wrap(p.event.text, 142, 2);
	}

	private static double height(Insta.Post p) {
		return ui.lie ? 104 : 22 + 170 + 20 + caption(p).size() * 8 + 12;
	}

	/** "Follow" for the posts of the others. */
	private static boolean follow(String author, double x, double y, double w, boolean dark) {
		boolean on = Insta.follows(author);
		ui.round(x, y, w, 13, 5, on ? dark ? 0x40FFFFFF : FIELD : dark ? 0x70303238 : accent());
		ui.center(ui.trim(tr(on ? "insta.following" : "insta.follow"), w - 4, 2), x + w / 2, y + 4, 2, on && !dark ? INK : WHITE);
		if (!ui.clicked(x, y, w, 13)) return false;
		Insta.follow(author);
		return true;
	}

	private static boolean visit(String author) {
		ui.unclip();
		profile = author;
		go(App.IPROFILE);
		return true;
	}

	/** Returns true when it opened another screen. */
	private static boolean card(Insta.Post p, double y) {
		boolean mine = p.event.author.equals(Insta.me()), lie = ui.lie;
		// on its side the picture is at the left, all the rest beside it
		double top = lie ? y : y + 22, tall = lie ? 98 : 170;
		screen(p, 0, top, 160, tall);
		if (p.video() && ui.clicked(0, top, 160, tall)) {
			if (!p.event.id.equals(playing)) play(p);
			else if (opened) Film.toggle();
		}
		ui.shift(160, 0);
		face(p.event.game, 8, y + 3, 15);
		ui.text(ui.trim(Insta.nameOf(p.event), 74, 2.6), 28, y + 4, 2.6, INK);
		ui.text(p.event.waiting ? tr("insta.waiting") : when(p.event.time), 28, y + 13, 1.9, DIM);
		if (!mine) follow(p.event.author, 112, y + 4, 42, false);
		if (ui.clicked(6, y, 100, 21)) return visit(p.event.author);
		double a = lie ? y + 88 : y + 202;
		boolean liked = p.likes.contains(Insta.me());
		ui.icon("heart", 15, a, 3, liked ? PINK : INK);
		ui.text("" + p.likes.size(), 23, a - 2.5, 2, INK);
		if (ui.clicked(6, a - 9, 34, 18)) Insta.like(p);
		ui.icon("message", 51, a, 3, INK);
		ui.text("" + p.comments.size(), 59, a - 2.5, 2, INK);
		boolean comments = ui.clicked(42, a - 9, 34, 18);
		trash(p, 146, a, INK);
		double t = lie ? y + 26 : y + 212;
		List<String> said = caption(p);
		for (String s : lie ? said.subList(0, Math.min(6, said.size())) : said) {
			ui.text(s, 9, t, 2, INK);
			t += 8;
		}
		ui.shift(0, 0);
		ui.rect(8, lie ? y + 101 : t + 5, ui.w - 16, 0.4, LINE);
		if (comments) discuss(p);
		return comments;
	}

	private static void discuss(Insta.Post p) {
		ui.unclip();
		open = p.event.id;
		go(App.ICOMMENTS);
	}

	/** Two clicks: the bin deletes our post, the flag reports the one of somebody else. */
	private static void trash(Insta.Post p, double x, double y, int ink) {
		boolean asked = deleteAsked.equals(p.event.id);
		boolean mine = p.event.author.equals(Insta.me());
		ui.icon(mine ? "trash" : "flag", x, y, 3, asked ? RED : ink);
		if (!ui.clicked(x - 10, y - 9, 20, 18)) return;
		if (asked && mine) Insta.delete(p);
		else if (asked) {
			Insta.report(p);
			toast(tr("insta.reported"));
		} else toast(tr(mine ? "press_again" : "insta.report_again"));
		deleteAsked = p.event.id;
	}

	/** The photo of a post, or its video when it is the one that plays. */
	private static void screen(Insta.Post p, double x, double y, double w, double h) {
		BufferedImage img = Insta.photo(p);
		boolean here = p.video() && p.event.id.equals(playing);
		if (here && !opened) {
			String file = Insta.video(p);
			if (file != null) {
				Film.open(file);
				opened = true;
			}
		}
		ui.rect(x, y, w, h, FIELD);
		if (here && opened && Film.PICTURE.w > 0) {
			double[] b = shape(Film.PICTURE.w, Film.PICTURE.h, x, y, w, h);
			ui.live(Film.PICTURE.id, Film.PICTURE.w, Film.PICTURE.h, false, false, b[0], b[1], b[2], b[3]);
		} else if (img != null) {
			double[] b = shape(img.getWidth(), img.getHeight(), x, y, w, h);
			ui.picture(img, b[0], b[1], b[2], b[3]);
		} else ui.icon("insta", x + w / 2, y + h / 2, 5, DIM);
		if (here && !opened) {
			ui.round(x + w / 2 - 32, y + h / 2 - 7, 64, 14, 7, 0xA0000000);
			ui.center(tr(Film.broken ? "video.broken" : "photo_loading"), x + w / 2, y + h / 2 - 2.6, 2, WHITE);
		} else if (p.video() && !(here && Film.playing)) {
			ui.disc(x + w / 2, y + h / 2, 11, 0x90000000);
			ui.icon("play", x + w / 2 + 1, y + h / 2, 3.6, WHITE);
		}
	}

	/** Pictures of a phone that lay, and all of them on one that lies, are seen whole. */
	private static double[] shape(int tw, int th, double x, double y, double w, double h) {
		return ui.lie || tw > th ? Ui.whole(tw, th, x, y, w, h) : new double[] {x, y, w, h};
	}

	private static void play(Insta.Post p) {
		stop();
		playing = p.event.id;
	}

	private static void stop() {
		if (opened) Film.close();
		opened = false;
		playing = "";
	}

	/** True while the screen has to be drawn again without a click. */
	static boolean animated() {
		return app == App.ISTORY || app == App.IREELS && !Film.playing || insta() && !playing.isEmpty() && Film.PICTURE.w == 0;
	}

	/** Only videos, one for each screen: the wheel goes to the next. */
	static void reels() {
		List<Insta.Post> all = Insta.feed.stream().filter(Insta.Post::video).toList();
		ui.fill(0xFF000000);
		if (all.isEmpty()) {
			ui.icon("reels", ui.w / 2, ui.lie ? 65 : 130, 8, SOFT);
			ui.center(tr("insta.no_reels"), ui.w / 2, ui.lie ? 95 : 160, 2, WHITE);
			nav(1);
			return;
		}
		if (ui.wheel != 0) reel -= (int) Math.signum(ui.wheel);
		reel = Math.clamp(reel, 0, all.size() - 1);
		Insta.Post p = all.get(reel);
		if (!p.event.id.equals(playing)) play(p);
		double foot = low(BOTTOM), r = ui.w - 160;
		screen(p, ui.left, 0, ui.full, foot);
		if (opened && !Film.playing && Film.total > 0 && Film.at >= Film.total - 1) Film.toggle(); // from the start again
		ui.gradient(ui.left, 0, ui.full, 34, 0x90000000, 0);
		ui.gradient(ui.left, foot - 70, ui.full, 70, 0, 0xB0000000);
		ui.text("Reel", 10, 22, 4, WHITE);
		face(p.event.game, 8, foot - 42, 14);
		ui.text(ui.trim(Insta.nameOf(p.event), 50, 2.4), 26, foot - 38.4, 2.4, WHITE);
		boolean mine = p.event.author.equals(Insta.me());
		if (!mine) follow(p.event.author, 80, foot - 41.4, 42, true);
		List<String> text = ui.wrap(p.event.text, r + 122, 2);
		for (int i = 0; i < Math.min(2, text.size()); i++) ui.text(text.get(i), 8, foot - 22 + i * 9, 2, WHITE);
		ui.icon("heart", r + 146, foot - 102, 4, p.likes.contains(Insta.me()) ? PINK : WHITE);
		ui.center("" + p.likes.size(), r + 146, foot - 92, 2, WHITE);
		if (ui.clicked(r + 134, foot - 114, 24, 30)) Insta.like(p);
		ui.icon("message", r + 146, foot - 68, 4, WHITE);
		ui.center("" + p.comments.size(), r + 146, foot - 58, 2, WHITE);
		if (ui.clicked(r + 134, foot - 80, 24, 30)) {
			discuss(p);
			return;
		}
		trash(p, r + 146, foot - 34, WHITE);
		if (ui.clicked(6, foot - 46, 70, 20)) {
			visit(p.event.author);
			return;
		}
		if (ui.clicked(0, 40, r + 132, foot - 90) && opened) Film.toggle();
		nav(1);
	}

	/** Everybody who did something here, and all the posts. */
	static void search() {
		ui.round(8, 20, ui.w - 16, 18, 8, FIELD);
		ui.icon("search", 18, 29, 2.4, DIM);
		ui.text(draft.isEmpty() ? tr("insta.search") : ui.trim(draft, 116, 2), 27, 26.4, 2, draft.isEmpty() ? DIM : INK);
		String look = draft.strip().toLowerCase(java.util.Locale.ROOT);
		List<Insta.Event> who = Insta.people.values().stream().filter(e -> !e.author.equals(Insta.me()) && Insta.nameOf(e).toLowerCase(java.util.Locale.ROOT).contains(look)).toList();
		List<Insta.Post> all = Insta.feed.stream().filter(p -> look.isEmpty() || p.event.text.toLowerCase(java.util.Locale.ROOT).contains(look)).toList();
		int cols = ui.lie ? 6 : 3;
		double y0 = list(43, BOTTOM, lines(who.size()) * 24 + (all.size() + cols - 1) / cols * 53 + 8);
		for (int i = 0; i < who.size(); i++) {
			Insta.Event e = who.get(i);
			double y = cell(i, y0, 24);
			if (y > 19 && y < BOTTOM) {
				face(e.game, 9, y + 4, 16);
				ui.text(ui.trim(Insta.nameOf(e), 74, 2.6), 31, y + 5, 2.6, INK);
				ui.text(ui.trim(tr("insta.followers", Insta.followers(e.author)), 74, 2), 31, y + 14.6, 2, DIM);
				follow(e.author, 110, y + 6, 42, false);
				if (ui.clicked(4, y, 100, 24)) {
					visit(e.author);
					return;
				}
			}
		}
		ui.shift(ui.lie ? 2 : 0, 0);
		if (who.isEmpty() && all.isEmpty()) ui.center(tr("insta.nobody"), ui.w / 2, ui.lie ? 90 : 130, 2, DIM);
		if (grid(all, y0 + lines(who.size()) * 24 + 2, 43, cols)) return;
		ui.unclip();
		nav(3);
	}

	private static boolean grid(List<Insta.Post> all, double y0, double top, int cols) {
		for (int i = 0; i < all.size(); i++) {
			double x = 2 + i % cols * 52.5, y = y0 + 3 + i / cols * 53;
			if (y < top - 53 || y > BOTTOM) continue;
			ui.rect(x, y, 51, 51, FIELD);
			BufferedImage img = Insta.photo(all.get(i));
			if (img != null) ui.picture(img, x, y, 51, 51);
			if (all.get(i).video()) ui.icon("reels", x + 44, y + 7, 2.2, WHITE);
			if (ui.clicked(x, y, 51, 51)) {
				discuss(all.get(i));
				return true;
			}
		}
		return false;
	}

	/** Likes, comments and new followers. */
	static void activity() {
		title(tr("insta.activity"), true);
		List<Insta.Event> all = Insta.activity();
		if (all.isEmpty()) empty("insta.no_activity");
		double y0 = list(43, 298, lines(all.size()) * 27);
		for (int i = 0; i < all.size(); i++) {
			Insta.Event e = all.get(i);
			double y = cell(i, y0, 27);
			if (y > 16 && y < 298) {
				if (e.time > Insta.state.activity) ui.disc(4.5, y + 13, 1.6, accent());
				face(e.game, 9, y + 5, 16);
				String said = tr(e.kind.equals("follow") ? "insta.follows_you" : e.kind.equals("like") ? "insta.liked" : "insta.commented");
				ui.text(ui.trim(Insta.nameOf(e) + " · " + when(e.time), 92, 2), 31, y + 5, 2, DIM);
				ui.text(ui.trim(e.kind.equals("comment") ? e.text : said, 92, 2), 31, y + 14.6, 2, INK);
				Insta.Post p = Insta.posts.get(e.target);
				if (p == null) {
					follow(e.author, 126, y + 7, 30, false);
				} else {
					BufferedImage img = Insta.photo(p);
					if (img != null) ui.picture(img, 134, y + 4, 18, 18);
				}
				if (ui.clicked(4, y, p == null ? 120 : 152, 27)) {
					if (p == null) visit(e.author);
					else discuss(p);
					return;
				}
			}
		}
		ui.unclip();
	}

	private static void tell(String author) {
		ui.unclip();
		teller = author;
		List<Insta.Post> all = Insta.stories.get(author);
		tale = 0;
		while (tale < all.size() - 1 && Insta.state.seen.contains(all.get(tale).event.id)) tale++;
		if (allSeen(author)) tale = 0;
		taleSince = 0;
		go(App.ISTORY);
	}

	/** Full screen: a photo stays five seconds, a video until its end; left and right go back and forth. */
	static void story() {
		List<Insta.Post> all = Insta.stories.get(teller);
		if (all == null || tale >= all.size()) {
			go(App.INSTA);
			return;
		}
		tale = Math.max(0, tale);
		Insta.Post p = all.get(tale);
		ui.fill(0xFF000000);
		if (p.video() && !p.event.id.equals(playing)) play(p);
		screen(p, ui.left, 0, ui.full, ui.h);
		double r = ui.w - 160;
		long now = System.currentTimeMillis();
		boolean ready = p.video() ? opened && Film.total > 0 : Insta.photo(p) != null;
		if (!ready || taleSince == 0) taleSince = now;
		if (ready) Insta.seen(p);
		double part = p.video() ? ready ? (Film.at + 1.0) / Film.total : 0 : (now - taleSince) / (double) STORY;
		ui.gradient(ui.left, 0, ui.full, 50, 0xA0000000, 0);
		double w = (r + 148 - (all.size() - 1) * 2) / all.size();
		for (int i = 0; i < all.size(); i++) {
			ui.round(6 + i * (w + 2), 18, w, 1.6, 0.8, 0x70FFFFFF);
			double full = i < tale ? 1 : i == tale ? Math.min(1, part) : 0;
			if (full > 0) ui.round(6 + i * (w + 2), 18, w * full, 1.6, 0.8, WHITE);
		}
		face(p.event.game, 7, 24, 14);
		ui.text(ui.trim(Insta.nameOf(p.event), 80, 2.4), 25, 26, 2.4, WHITE);
		ui.text(when(p.event.time), 25, 34, 1.9, SOFT);
		ui.icon("cross", r + 148, 31, 3, WHITE);
		List<String> text = ui.wrap(p.event.text, r + 136, 2.4);
		if (!p.event.text.isEmpty()) {
			double h = Math.min(4, text.size()) * 10 + 6, y = low(284) - h - (ui.lie ? 5 : 0);
			ui.round(6, y, r + 148, h, 6, 0x90000000);
			for (int i = 0; i < Math.min(4, text.size()); i++) ui.text(text.get(i), 12, y + 5 + i * 10, 2.4, WHITE);
		}
		boolean mine = p.event.author.equals(Insta.me());
		double foot = ui.lie ? 154 : 294;
		if (mine) trash(p, r + 146, foot, WHITE);
		else {
			ui.icon("heart", r + 146, foot, 4, p.likes.contains(Insta.me()) ? PINK : WHITE);
			if (ui.clicked(r + 136, foot - 10, 20, 20)) Insta.like(p);
			trash(p, r + 128, 31, WHITE);
		}
		if (ui.clicked(r + 138, 21, 20, 20)) {
			go(App.INSTA);
			return;
		}
		double third = ui.w * 0.31;
		int step = ui.clicked(0, 44, third, foot - 58) ? -1 : ui.clicked(third, 44, ui.w - third, foot - 58) || ready && (p.video() ? !Film.playing && Film.at >= Film.total - 1 : part >= 1) ? 1 : 0;
		if (step != 0) {
			tale += step;
			taleSince = 0;
			stop();
			if (tale >= all.size()) next();
		}
	}

	/** After the last story of somebody come the ones of the next who has new ones. */
	private static void next() {
		for (String author : Insta.stories.keySet()) {
			if (author.equals(Insta.me()) || author.equals(teller) || allSeen(author)) continue;
			teller = author;
			tale = 0;
			return;
		}
		go(App.INSTA);
	}

	private static void choose(boolean story) {
		asStory = story;
		pickForChat = false;
		pickForInsta = true;
		go(App.ALBUM);
	}

	static void compose(String photo) {
		title(tr(asStory ? "insta.new_story" : "insta.new"), true);
		BufferedImage img = Store.photo(photo);
		if (img == null) {
			empty("photo_loading");
			return;
		}
		ui.fit(48, 180, 0, 42);
		double[] b = shape(img.getWidth(), img.getHeight(), 35, 50, 90, 120);
		ui.picture(img, b[0], b[1], b[2], b[3]);
		if (Store.isVideo(photo)) {
			ui.icon("play", 80, 110, 5, WHITE);
			ui.center(tr("insta.seconds", Clip.MAX_SECONDS), 80, 172, 2, DIM);
		}
		ui.fit(178, 278, 160, 42);
		ui.round(8, 180, 144, 62, 6, FIELD);
		List<String> lines = ui.wrap(draft, 132, 2);
		for (int i = Math.max(0, lines.size() - 6); i < lines.size(); i++) ui.text(lines.get(i), 14, 185 + (i - Math.max(0, lines.size() - 6)) * 9, 2, INK);
		if (draft.isEmpty()) ui.text(tr("insta.caption"), 14, 185, 2, DIM);
		ui.center(ui.trim(tr("insta.everybody"), 150, 2), 80, 246, 2, DIM);
		if (button(tr("insta.publish"), 80, 268, 100, PINK)) publish(photo);
	}

	static void publish(String photo) {
		BufferedImage img = Store.photo(photo);
		if (img == null) return;
		if (Store.isVideo(photo)) {
			Insta.publishVideo(photo, img, draft.strip(), asStory);
			draft = "";
			go(App.INSTA);
			toast(tr("insta.preparing"));
			return;
		}
		if (!Insta.publish(img, draft.strip(), asStory)) {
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
		boolean lie = ui.lie;
		double total = (lie ? 0 : 128) + (p.comments.isEmpty() ? 20 : 0), py = 43, tall = 122;
		if (lie) { // the picture stays at the left
			tall = 116;
			screen(p, 2, py, 156, tall);
			ui.shift(160, 0);
		}
		for (Insta.Event e : p.comments) total += ui.wrap(e.text, 112, 2).size() * 8 + 20;
		double y = list(43, 268, total);
		if (!lie) {
			py = y;
			if (y + tall > 43) screen(p, 0, y, 160, tall);
			y += 124;
		}
		if (p.video() && ui.clicked(lie ? -158 : 0, py, lie ? 156 : 160, tall)) {
			if (!p.event.id.equals(playing)) play(p);
			else if (opened) Film.toggle();
		}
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
		ui.shift(160, 0);
		double foot = low(277);
		ui.rect(0, foot - 7, 160, 50, BASE);
		ui.round(8, foot, 124, 16, 8, FIELD);
		String shown = draft;
		while (ui.width(shown, 2) > 112) shown = shown.substring(shown.offsetByCodePoints(0, 1));
		ui.text(draft.isEmpty() ? tr("write") : shown, 14, foot + 5, 2, draft.isEmpty() ? DIM : INK);
		if (ui.roundButton("send", 145, foot + 8, 10, PINK, WHITE)) sendComment();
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
		Insta.Event who = Insta.people.get(profile);
		Minecraft mc = Minecraft.getInstance();
		title(mine ? mc.getUser().getName() : who == null ? "?" : Insta.nameOf(who), true);
		if (mine || who != null) {
			if (Insta.stories.containsKey(profile)) {
				ui.round(7, 47, 34, 34, 5, allSeen(profile) ? DIM : PINK);
				ui.round(8.5, 48.5, 31, 31, 4, BASE);
			}
			face(mine ? mc.getUser().getProfileId() : who.game, 10, 50, 28);
			if (Insta.stories.containsKey(profile) && ui.clicked(7, 47, 34, 34)) {
				tell(profile);
				return;
			}
		}
		int[] numbers = {all.size(), Insta.followers(profile), Insta.following(profile)};
		String[] names = {"insta.n_posts", "insta.n_followers", "insta.n_following"};
		for (int i = 0; i < 3; i++) {
			ui.center("" + numbers[i], 63 + i * 38, 54, 3.4, INK);
			ui.center(ui.trim(tr(names[i]), 37, 1.9), 63 + i * 38, 67, 1.9, DIM);
		}
		double top = ui.lie ? 43 : mine ? 86 : 104;
		if (!mine) follow(profile, 8, 86, 144, false);
		ui.shift(160, 0);
		double y0 = list(top, BOTTOM, (all.size() + 2) / 3 * 53 + 4);
		if (grid(all, y0, top, 3)) return;
		ui.unclip();
		nav(mine ? 4 : 5);
	}

	static void reset() {
		deleteAsked = "";
		if (app == App.IACTIVITY) activityOpen = true;
		else if (activityOpen) {
			activityOpen = false;
			Insta.activityRead(); // the marks stay while it is open
		}
		stop();
	}

	private static boolean activityOpen;
}
