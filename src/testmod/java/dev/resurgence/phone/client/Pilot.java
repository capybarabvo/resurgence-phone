package dev.resurgence.phone.client;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

/** Reads commands from cmd.txt in the run folder and answers in out.txt. */
public class Pilot implements ClientModInitializer {
	private final ArrayDeque<String> queue = new ArrayDeque<>();
	private int read, wait;
	private static long phase, crossings, heard;

	@Override
	public void onInitializeClient() {
		// a tone instead of the real microphone, a counter instead of the real speakers
		Voice.testMicrophone = () -> {
			short[] pcm = new short[480];
			for (int i = 0; i < pcm.length; i++) pcm[i] = (short) (6000 * Math.sin(phase++ * 2 * Math.PI * 440 / 24000));
			return pcm;
		};
		Voice.testSpeaker = pcm -> {
			for (int i = 1; i < pcm.length; i++) if (pcm[i - 1] < 0 && pcm[i] >= 0) crossings++;
			heard++;
		};
		ClientTickEvents.END_CLIENT_TICK.register(this::tick);
	}

	private void tick(Minecraft mc) {
		try {
			Path f = Path.of("cmd.txt");
			if (Files.exists(f)) {
				List<String> all = Files.readAllLines(f);
				for (; read < all.size(); read++) queue.add(all.get(read).strip());
			}
			if (wait > 0) {
				wait--;
				return;
			}
			while (!queue.isEmpty() && wait == 0) run(mc, queue.poll());
		} catch (Throwable t) {
			say("ERROR " + t);
			t.printStackTrace();
		}
	}

	private static Store.Group group() {
		return Store.book.groups.values().stream().reduce((a, b) -> b).orElseThrow(); // the newest
	}

	private static java.util.UUID byName(String name) {
		for (var e : Store.book.contacts.entrySet()) if (e.getValue().name.equals(name)) return java.util.UUID.fromString(e.getKey());
		for (Store.Group g : Store.book.groups.values()) for (var e : g.members.entrySet()) if (e.getValue().name.equals(name)) return java.util.UUID.fromString(e.getKey());
		throw new IllegalArgumentException(name);
	}

	private static java.util.UUID friend() {
		return Store.book.contacts.keySet().stream().map(java.util.UUID::fromString).min(java.util.Comparator.comparing(id -> !Link.online(id))).orElseThrow();
	}

	private static String file(String name) {
		try {
			return Files.readString(Path.of(name));
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	private static void write(String name, String text) {
		try {
			Files.writeString(Path.of(name), text);
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	static void say(String s) {
		try {
			Files.writeString(Path.of("out.txt"), s + "\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	/** Drawn at once: from 26.1 on the real mouse is read before the next drawing. */
	private static void tap(boolean down) {
		if (down) PhoneUi.press();
		else PhoneUi.release();
		if (Minecraft.getInstance().player != null) PhoneUi.draw();
	}

	/** Where a point of the canvas is in the window, from -1 to 1. */
	private static double[] window(double x, double y) {
		double[] o = PhoneView.toScreen(0, 0), i = PhoneView.toScreen(1, 0), j = PhoneView.toScreen(0, 1);
		double a = i[0] - o[0], b = j[0] - o[0], c = i[1] - o[1], d = j[1] - o[1], det = a * d - b * c;
		return new double[] {((x - o[0]) * d - (y - o[1]) * b) / det, ((y - o[1]) * a - (x - o[0]) * c) / det};
	}

	private static int move(String v) {
		if (v.length() < 4) return Integer.parseInt(v);
		return v.charAt(0) - 'a' + (v.charAt(1) - '1') * 8 | v.charAt(2) - 'a' + (v.charAt(3) - '1') * 8 << 6;
	}

	private void run(Minecraft mc, String line) {
		if (line.isEmpty()) return;
		String[] a = line.split(" ", 2);
		String arg = a.length > 1 ? a[1] : "";
		switch (a[0]) {
			case "wait" -> wait = Integer.parseInt(arg);
			case "world" -> mc.createWorldOpenFlows().createFreshLevel("pilot" + System.currentTimeMillis(),
					new LevelSettings("Pilot", GameType.CREATIVE, false, Difficulty.PEACEFUL, true, new GameRules(WorldDataConfiguration.DEFAULT.enabledFeatures()), WorldDataConfiguration.DEFAULT),
					new WorldOptions(Long.parseLong(arg), true, false), WorldPresets::createNormalWorldDimensions, new TitleScreen());
			case "lan" -> {
				mc.getSingleplayerServer().setUsesAuthentication(false);
				boolean ok = mc.getSingleplayerServer().publishServer(GameType.CREATIVE, true, Integer.parseInt(arg));
				mc.getSingleplayerServer().setUsesAuthentication(false);
				say("lan " + ok);
			}
			case "join" -> {
				if (mc.level != null) mc.disconnectFromWorld(net.minecraft.network.chat.Component.empty());
				ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(arg), new ServerData("t", arg, ServerData.Type.OTHER), false, null);
			}
			case "cmd" -> mc.player.connection.sendCommand(arg);
			case "open" -> PhoneClient.open();
			case "close" -> mc.screen.onClose();
			case "keep" -> {
				PhoneView.held = true;
				mc.setScreen(null);
			}
			case "press" -> mc.screen.keyPressed(new net.minecraft.client.input.KeyEvent(Integer.parseInt(arg), 0, 0));
			case "drop" -> say("drop " + PhoneView.lensDrop());
			case "stow" -> PhoneView.stowed = !PhoneView.stowed;
			case "slot" -> mc.player.getInventory().setSelectedSlot(Integer.parseInt(arg));
			case "look" -> {
				String[] v = arg.split(" ");
				mc.player.setYRot(Float.parseFloat(v[0]));
				mc.player.setXRot(Float.parseFloat(v[1]));
			}
			case "view" -> mc.options.setCameraType(net.minecraft.client.CameraType.values()[Integer.parseInt(arg)]);
			case "app" -> PhoneUi.go(PhoneUi.App.valueOf(arg));
			case "click" -> {
				String[] v = arg.split(" ");
				PhoneUi.mouse(Double.parseDouble(v[0]), Double.parseDouble(v[1]));
				tap(true);
				wait = 4;
			}
			// a real mouse event at the window position where that phone point is drawn
			case "mouse" -> {
				String[] v = arg.split(" ");
				double[] n = window(Double.parseDouble(v[0]), Double.parseDouble(v[1]));
				double nx = n[0], ny = n[1];
				mc.screen.mouseClicked(new net.minecraft.client.input.MouseButtonEvent((nx + 1) / 2 * mc.screen.width, (1 - ny) / 2 * mc.screen.height,
						new net.minecraft.client.input.MouseButtonInfo(0, 0)), false);
				wait = 4;
			}
			// drag <button> <phone x> <phone y> <dx> <dy> : press, move in ten steps, release, through the game's own mouse handler
			case "drag" -> {
				String[] v = arg.split(" ");
				double[] n = window(Double.parseDouble(v[1]), Double.parseDouble(v[2]));
				double sw = mc.getWindow().getScreenWidth(), sh = mc.getWindow().getScreenHeight();
				double px = (n[0] + 1) / 2 * sw, py = (1 - n[1]) / 2 * sh;
				double gx = mc.screen.width / sw, gy = mc.screen.height / sh, dx = Double.parseDouble(v[3]) / 10, dy = Double.parseDouble(v[4]) / 10;
				var info = new net.minecraft.client.input.MouseButtonInfo(Integer.parseInt(v[0]), 0);
				float yaw = mc.player.getYRot(), pitch = mc.player.getXRot();
				var screen = mc.screen;
				screen.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(px * gx, py * gy, info), false);
				for (int i = 1; i <= 10; i++) screen.mouseDragged(new net.minecraft.client.input.MouseButtonEvent((px + dx * i) * gx, (py + dy * i) * gy, info), dx * gx, dy * gy);
				int locked = org.lwjgl.glfw.GLFW.glfwGetInputMode(mc.getWindow().handle(), org.lwjgl.glfw.GLFW.GLFW_CURSOR);
				screen.mouseReleased(new net.minecraft.client.input.MouseButtonEvent((px + dx * 10) * gx, (py + dy * 10) * gy, info));
				int free = org.lwjgl.glfw.GLFW.glfwGetInputMode(mc.getWindow().handle(), org.lwjgl.glfw.GLFW.GLFW_CURSOR);
				say("drag " + arg + " yaw=" + (mc.player.getYRot() - yaw) + " pitch=" + (mc.player.getXRot() - pitch) + " cursor=" + Integer.toHexString(locked) + ">" + Integer.toHexString(free)
						+ " app=" + PhoneUi.app + " open=" + PhoneView.open());
			}
			// back from the task bar without taking the keyboard from the person at this computer
			case "show" -> org.lwjgl.system.windows.User32.ShowWindow(org.lwjgl.glfw.GLFWNativeWin32.glfwGetWin32Window(mc.getWindow().handle()), 4);
			case "hide" -> org.lwjgl.glfw.GLFW.glfwIconifyWindow(mc.getWindow().handle());
			case "mode" -> PhoneUi.mode = Integer.parseInt(arg);
			case "ring" -> {
				CallClient.name = "Prova";
				CallClient.peer = java.util.UUID.randomUUID();
				try {
					var began = CallClient.class.getDeclaredField("began");
					began.setAccessible(true);
					began.setLong(null, System.currentTimeMillis());
				} catch (ReflectiveOperationException e) {
					say("ERROR " + e);
				}
				CallClient.camera = true;
				Lens.front = true;
				CallClient.state = arg.equals("on") ? CallClient.State.RINGING : CallClient.State.NONE;
				PhoneUi.go(arg.equals("on") ? PhoneUi.App.CALL : PhoneUi.App.HOME);
			}
			case "type" -> PhoneUi.type(arg);
			case "erase" -> PhoneUi.erase();
			case "enter" -> PhoneUi.enter();
			case "peer" -> CallClient.parties.values().forEach(q -> {
				try {
					if (q.film().last() != null) javax.imageio.ImageIO.write(q.film().last(), "png", new java.io.File(arg + ".png"));
				} catch (java.io.IOException e) {
					say("ERROR " + e);
				}
				say("peer " + arg + " " + q.film().w + "x" + q.film().h + " shown=" + CallClient.framesShown + " sent=" + CallClient.framesSent + " bytes=" + CallClient.bytesSent);
			});
			case "wheel" -> PhoneUi.wheel(Double.parseDouble(arg));
			case "shot" -> Screenshot.takeScreenshot(mc.getMainRenderTarget(), img -> {
				try (img) {
					img.writeToFile(Path.of(arg + ".png"));
					say("shot " + arg);
				} catch (java.io.IOException e) {
					say("ERROR " + e);
				}
			});
			case "stat" -> say(arg + " fps=" + mc.getFps() + " app=" + PhoneUi.app + " call=" + CallClient.state + " sent=" + CallClient.framesSent + " shown=" + CallClient.framesShown
					+ " passes=" + Lens.passCount + " passMs=" + (Lens.passCount == 0 ? 0 : Lens.passNanos / Lens.passCount / 10000 / 100.0)
					+ " uiDraws=" + PhoneUi.draws + " uiMs=" + (PhoneUi.draws == 0 ? 0 : PhoneUi.drawNanos / PhoneUi.draws / 10000 / 100.0)
					+ " pictures=" + PhoneUi.MAIN.count + " paintMs=" + (PhoneUi.draws == 0 ? 0 : Ui.paintNanos / PhoneUi.draws / 10000 / 100.0) + " tube=" + Tube.pictures + " at=" + System.currentTimeMillis()
					+ " photos=" + Store.album().size() + " players=" + (mc.getConnection() == null ? 0 : mc.getConnection().getOnlinePlayers().size())
					+ " pos=" + (mc.player == null ? "-" : mc.player.blockPosition().toShortString()));
			case "shaders" -> {
				try {
					Class<?> iris = Class.forName("net.irisshaders.iris.Iris");
					Object cfg = iris.getMethod("getIrisConfig").invoke(null);
					cfg.getClass().getMethod("setShadersEnabled", boolean.class).invoke(cfg, arg.equals("on"));
					iris.getMethod("reload").invoke(null);
					say("shaders " + arg + " pack=" + iris.getMethod("getCurrentPackName").invoke(null));
				} catch (ReflectiveOperationException e) {
					say("ERROR " + e + " " + e.getCause());
				}
			}
			case "flash" -> {
				String[] v = arg.split(" ");
				Flash.start(v[0], Integer.parseInt(v[1]));
			}
			case "count" -> Side.count(arg);
			case "fly" -> {
				mc.player.getAbilities().flying = arg.equals("on");
				mc.options.keyUp.setDown(arg.equals("on"));
			}
			case "side" -> Side.command(arg);
			case "strip" -> Strip.start(arg.split(" ")[0], Integer.parseInt(arg.split(" ")[1]));
			case "wall" -> mc.options.renderDistance().set(Integer.parseInt(arg));
			case "option" -> {
				if (arg.equals("nofps")) {
					mc.options.enableVsync().set(false);
					mc.options.framerateLimit().set(260);
				}
			}
			// codes go through files, so the clipboard of this computer is never touched
			case "code" -> {
				Friends.open();
				Link.prepareCode();
				write(arg, Link.code(mc.getUser().getName()));
				say("code reachable=" + Link.reachable());
			}
			case "friend" -> Friends.paste(file(arg));
			case "bridge" -> Store.settings.bridge = arg;
			case "nodirect" -> Link.testNoDirect = arg.equals("on");
			case "hold" -> PhoneClient.take();
			case "away" -> PhoneClient.stow();
			case "yes" -> Friends.accept(Store.book.asking.keySet().iterator().next());
			case "group" -> {
				String[] v = arg.split(" ");
				java.util.List<java.util.UUID> who = new java.util.ArrayList<>();
				for (String n : v[1].split(",")) who.add(byName(n));
				Friends.gather(null, v[0], who);
			}
			case "gchat" -> PhoneUi.chat(group());
			case "gmsg" -> PhoneUi.post(group(), arg, "");
			case "gphoto" -> PhoneUi.post(group(), "", Store.album().stream().filter(n -> !Store.isVideo(n)).findFirst().orElseThrow());
			case "gdial" -> CallClient.dial(group(), arg.equals("video"));
			case "gout" -> Friends.takeOut(group(), byName(arg).toString());
			case "gleave" -> Friends.leave(group());
			case "ask" -> group().members.forEach((id, m) -> {
				if (m.name.equals(arg)) Friends.ask(id, m);
			});
			case "film" -> {
				PhoneUi.photo = Store.album().stream().filter(Store::isVideo).findFirst().orElseThrow();
				PhoneUi.go(PhoneUi.App.FILM);
			}
			case "rec" -> {
				if (arg.equals("on")) Video.start(false);
				else Video.stop();
			}
			case "vstat" -> say(arg + " rec=" + Video.on() + " new=" + Video.shots + " repeated=" + Video.repeated + " film=" + Film.at + "/" + Film.total + " drawn=" + Film.shown + " playing=" + Film.playing + " broken=" + Film.broken
					+ " held=" + PhoneView.held + " open=" + PhoneView.open() + " app=" + PhoneUi.app + " fps=" + mc.getFps() + " passes=" + Lens.passCount + " readMs=" + (Lens.readCount == 0 ? 0 : Lens.readNanos / Lens.readCount / 10000 / 100.0) + " album=" + Store.album().size() + " toast=" + PhoneUi.toast);
			case "net" -> {
				StringBuilder b = new StringBuilder(arg + " bridge=" + Bridge.ready() + " toast=" + PhoneUi.toast + " asking=");
				Store.book.asking.values().forEach(m -> b.append(m.name + " "));
				b.append("asked=");
				Store.book.asked.values().forEach(m -> b.append(m.name + " "));
				b.append("friends=");
				Store.book.contacts.forEach((id, c) -> b.append(c.name + (Link.online(java.util.UUID.fromString(id)) ? Link.bridged(java.util.UUID.fromString(id)) ? "(bridge) " : "(direct) " : "(off) ")));
				for (Store.Group g : Store.book.groups.values()) {
					b.append("\n   group " + g.name + (g.over ? " OVER" : "") + " unread=" + g.unread + " calling=" + CallClient.ongoing(g.id).size() + " members=");
					g.members.forEach((id, m) -> b.append(m.name + (Link.online(java.util.UUID.fromString(id)) ? Link.bridged(java.util.UUID.fromString(id)) ? "(bridge) " : "(direct) " : "(off) ")));
					for (Store.Message m : g.messages) b.append("\n      " + (m.mine ? "me" : Store.nameOf(java.util.UUID.fromString(m.from))) + ": " + m.text + (m.photo.isEmpty() ? "" : "[photo]") + " status=" + m.status + (m.missing == null ? "" : " missing=" + m.missing.size()));
				}
				b.append("\n   call=" + CallClient.state + " " + CallClient.name + " with=");
				CallClient.parties.values().forEach(p -> b.append(Store.nameOf(p.id) + (p.camera ? "+video " + p.film().w + "x" + p.film().h : "") + (p.muted ? "+muted" : "") + (CallClient.silenced.contains(p.id) ? "+silenced" : "") + (p.deaf.isEmpty() ? "" : "+deafTo" + p.deaf.stream().map(q -> q.equals(CallClient.me()) ? "me" : Store.nameOf(q)).toList()) + " "));
				b.append("sent=" + CallClient.framesSent + " shown=" + CallClient.framesShown + " voice=" + heard + " Hz=" + (heard == 0 ? 0 : crossings * 50 / heard));
				say(b.toString());
			}
			case "account" -> say(arg + " account=" + Account.ask + " open=" + Account.open + " known=" + Account.known() + " busy=" + Account.busy + " problem=" + Account.problem + " me=" + Friends.myId().substring(0, 8) + " root=" + Store.root());
			case "enter-code" -> Account.enter(arg);
			case "report" -> Insta.report(Insta.feed.getFirst());
			case "nvidium" -> NvidiumHelp.off = arg.equals("off");

			case "story" -> say("story " + Insta.publish(Store.photo(Store.album().getFirst()), arg, true));
			case "reel" -> {
				String film = Store.album().stream().filter(Store::isVideo).findFirst().orElse("");
				Store.withPhoto(film, img -> Insta.publishVideo(film, img, arg, arg.startsWith("story")), () -> say("ERROR no video"));
			}
			case "followall" -> Insta.people.keySet().forEach(k -> { if (!k.equals(Insta.me()) && !Insta.follows(k)) Insta.follow(k); });
			case "gram" -> say("gram " + arg + " posts=" + Insta.feed.size() + " videos=" + Insta.feed.stream().filter(Insta.Post::video).count() + " stories=" + Insta.stories.size() + " out=" + Insta.state.out.size()
					+ " activity=" + Insta.activity().size() + " film=" + Film.at + "/" + Film.total + " playing=" + Film.playing + " w=" + Film.PICTURE.w);
			case "share" -> CallClient.toggleShare();
			case "turn" -> PhoneUi.turn();
			case "silence" -> CallClient.silence(byName(arg));
			case "admin" -> {
				if (Admin.mine()) Admin.open();
			}
			case "stories" -> {
				String who = Insta.stories.keySet().iterator().next();
				try {
					var tell = InstaUi.class.getDeclaredMethod("tell", String.class);
					tell.setAccessible(true);
					tell.invoke(null, who);
				} catch (ReflectiveOperationException e) {
					say("ERROR " + e);
				}
			}
			case "screenrec" -> {
				if (arg.equals("on")) Video.start(true);
				else Video.stop();
			}
			case "model" -> Store.settings.model = arg.equals("classic") ? "" : arg;
			case "color" -> {
				Store.settings.back = Integer.parseInt(arg.split(" ")[0], 16);
				Store.settings.frame = Integer.parseInt(arg.split(" ")[1], 16);
			}
			case "use" -> mc.options.keyUse.setDown(arg.equals("on"));
			case "most" -> Tube.most = Integer.parseInt(arg);
			case "volume" -> {
				PhoneUi.volume(Integer.parseInt(arg));
				say("volume " + Store.settings.media);
			}
			case "back" -> PhoneUi.back();
			case "change" -> {
				Account.startChange();
				PhoneUi.go(PhoneUi.App.CODE);
			}
			case "musicpc" -> {
				Tunes.swap();
				say("musicpc " + Store.settings.musicPc + " toast=" + PhoneUi.toast);
			}
			case "lockeach" -> Store.settings.lockEach = arg.equals("on");
			case "lock" -> PhoneUi.lock();
			case "kind" -> Account.kind = Integer.parseInt(arg);
			case "time" -> Strip.time(arg.split(" ")[0], Integer.parseInt(arg.split(" ")[1]));
			case "seasons" -> Store.settings.seasons = arg.equals("on");
			case "limit" -> mc.options.framerateLimit().set(Integer.parseInt(arg));
			case "tube" -> say(arg + " tube=" + Tube.state + " second=" + (int) Tube.lastAt + " plays=" + Tube.playing() + " tries=" + Tube.tries + " wide=" + Tube.wide() + " covers=" + Tube.covers() + " size=" + Tube.picture().w + "x" + Tube.picture().h + " pictures=" + Tube.pictures + " typing=" + Tube.typing() + " at=" + System.currentTimeMillis());
			case "page" -> {
				for (Page g : new Page[] {Craftware.PAGE, Tunes.PAGE}) say(arg + " " + g.icon() + "=" + g.state + " url=" + g.url() + " pictures=" + g.pictures + " typing=" + g.typing() + " busy=" + g.busy());
			}
			case "js" -> (PhoneUi.app == PhoneUi.App.WEB ? Craftware.PAGE : Tunes.PAGE).js(arg);
			case "ai" -> say(arg + " speaking=" + Ai.speaking() + " voice=" + Ai.voice() + " of " + Ai.voices.size() + " draft=" + Ai.draft + " toast=" + PhoneUi.toast);
			case "speak" -> Ai.say(arg);
			case "tubewindow" -> Store.settings.tubeWindow = arg.equals("on");
			// the videos of YouTube arrive no more, as when it stops them
			case "choke" -> {
				try {
					var f = Tube.class.getDeclaredField("browser");
					f.setAccessible(true);
					Tube.Browser b = (Tube.Browser) f.get(null);
					b.call("Network.enable", java.util.Map.of());
					b.call("Network.setBlockedURLs", java.util.Map.of("urls", arg.equals("on") ? java.util.List.of("*googlevideo.com*") : java.util.List.of()));
				} catch (ReflectiveOperationException e) {
					say("choke " + e);
				}
			}
			case "goto" -> Craftware.PAGE.open(arg);
			case "watch" -> {
				Tube.last = arg;
				PhoneUi.go(PhoneUi.App.TUBE);
			}
			case "checks" -> {
				String g = "https://www.google.com/search?q=";
				String[][] all = {{"minecraft wiki", g + "minecraft+wiki"}, {" minecraft.net ", "https://minecraft.net"}, {"it.wikipedia.org/wiki/Creeper", "https://it.wikipedia.org/wiki/Creeper"}, {"http://a.b/c", "http://a.b/c"},
						{"file:///C:/x", g + "file%3A%2F%2F%2FC%3A%2Fx"}, {"javascript:alert(1)", g + "javascript%3Aalert%281%29"}, {"3.5", g + "3.5"}, {"perché?", g + "perch%C3%A9%3F"}, {"https://", g + "https%3A%2F%2F"}};
				int bad = 0;
				Store.settings.bing = false;
				var jar = com.google.gson.JsonParser.parseString("[{'name':'a','session':true,'expires':-1,'size':2},{'name':'b','session':false,'expires':9}]").getAsJsonArray();
				// ran out after a silence; ran out while it still arrives; a slow network; it plays
				if (!Tube.halted(1100, 9000) || Tube.halted(1100, 500) || !Tube.halted(6100, 500) || Tube.halted(0, 60000) || !Tube.bare("https://m.youtube.com/watch?v=a&t=5s&list=b#x").equals("https://m.youtube.com/watch?v=a&list=b") || !Page.passing(jar).toString().equals("[{\"name\":\"a\"}]")) {
					bad++;
					say("BAD halted or cookies " + Page.passing(jar));
				}
				for (String[] c : all) if (!Craftware.address(c[0]).equals(c[1])) {
					bad++;
					say("BAD " + c[0] + " -> " + Craftware.address(c[0]));
				}
				java.util.List<String> cut = Ai.sentences("Ciao! Come va?\n• uno due. " + "parola ".repeat(60));
				if (cut.size() < 5 || !cut.get(0).equals("Ciao!") || cut.stream().anyMatch(s -> s.isEmpty() || s.length() > 180) || !Ai.plain("## Titolo\n**a** `b`\n- c").equals("Titolo\na b\n• c")) {
					bad++;
					say("BAD sentences " + cut + Ai.plain("## Titolo\n**a** `b`\n- c"));
				}
				say("checks bad=" + bad);
			}
			case "next" -> PhoneClient.next();
			case "zoom" -> PhoneUi.setZoom(Float.parseFloat(arg));
			case "quality" -> Store.settings.quality = Integer.parseInt(arg);
			case "font" -> SmoothFont.use(arg);
			case "clean" -> {
				// a quiet voice with noise and rumble: what comes out has to be louder in the words and not between them
				Devices.Clean c = new Devices.Clean();
				java.util.Random r = new java.util.Random(1);
				double[] out = new double[2];
				int most = 0;
				for (int f = 0; f < 600; f++) {
					boolean word = f / 25 % 2 == 0;
					short[] pcm = new short[Voice.FRAME];
					for (int i = 0; i < pcm.length; i++) {
						double t = (f * pcm.length + i) / (double) Voice.RATE;
						pcm[i] = (short) (r.nextGaussian() * 40 + 500 * Math.sin(2 * Math.PI * 30 * t) + (word ? 1100 * Math.sin(2 * Math.PI * 400 * t) : 0));
					}
					c.run(pcm, 1);
					for (short v : pcm) most = Math.max(most, Math.abs(v));
					if (f > 300 && f % 25 > 15) out[word ? 0 : 1] = Devices.loudness(pcm);
				}
				short[] tone = new short[Voice.FRAME];
				for (int i = 0; i < tone.length; i++) tone[i] = (short) (9000 * Math.sin(i * 0.4) + 3000 * Math.sin(i * 1.7));
				short[] back = Voice.decode(Voice.encode(tone));
				double wrong = 0, whole = 0;
				for (int i = 0; i < tone.length; i++) {
					wrong += Math.pow(back[i] - tone[i], 2);
					whole += Math.pow(tone[i], 2);
				}
				say("clean word=" + (int) out[0] + " (778 before) between=" + (int) out[1] + " (355 before) most=" + most + " codec=" + (int) (10 * Math.log10(whole / wrong)) + "dB " + (out[0] > 1500 && out[0] > out[1] * 20 ? "good" : "BAD"));
			}
			case "low" -> PhoneView.lower(Integer.parseInt(arg));
			case "publish" -> say("publish " + Insta.publish(Store.photo(Store.album().getFirst()), arg, false));
			case "like" -> Insta.like(Insta.feed.getFirst());
			case "comment" -> Insta.comment(Insta.feed.getFirst(), arg);
			case "unpost" -> Insta.delete(Insta.feed.getFirst());
			case "istat" -> say(arg + " reach=" + Insta.reachable + " posts=" + Insta.feed.size() + " out=" + Insta.state.out.size()
					+ (Insta.feed.isEmpty() ? "" : " top=" + Insta.feed.getFirst().event.text + " likes=" + Insta.feed.getFirst().likes.size() + " comments=" + Insta.feed.getFirst().comments.size() + " photo=" + (Insta.photo(Insta.feed.getFirst()) != null)));
			// the devices of this computer instead of the tone and the counter
			case "realmic" -> Voice.testMicrophone = null;
			case "realspk" -> Voice.testSpeaker = null;
			case "mic" -> Store.settings.microphone = arg;
			case "speaker" -> Store.settings.speaker = arg;
			case "boost" -> Store.settings.boost = Integer.parseInt(arg);
			case "heard" -> {
				say(arg + " frames=" + heard + " Hz=" + (heard == 0 ? 0 : crossings * 50 / heard) + " test=" + Devices.test + " level=" + (int) Devices.level + " mic=" + Store.settings.microphone + " speaker=" + Store.settings.speaker + " boost=" + Store.settings.boost + " toast=" + PhoneUi.toast);
				heard = crossings = 0;
			}
			case "upd" -> say(arg + " state=" + Updates.state + " running=" + Updates.running() + " version=" + Updates.version() + " waiting=" + Updates.waiting() + " mode=" + Store.settings.updates + " skipped=" + Store.settings.skipped + " mine=" + Updates.mine());
			case "updmode" -> Store.settings.updates = Integer.parseInt(arg);
			case "updlook" -> Updates.look();
			case "loss" -> Link.testLoss = Double.parseDouble(arg);
			case "chat" -> PhoneUi.chat(friend());
			case "msg" -> PhoneUi.post(friend(), arg, "");
			case "gif" -> Gif.bring(Path.of(arg));
			case "giflink" -> Gif.paste(arg);
			case "oldphone" -> Store.contact(friend()).phone = Integer.parseInt(arg);
			case "gifpost" -> PhoneUi.post(friend(), "", Gif.all().getFirst());
			case "ggif" -> PhoneUi.post(group(), "", Gif.all().getFirst());
			case "chips" -> GamesUi.jack = new Solo.Jack(Integer.parseInt(arg), new java.util.Random(1));
			case "screens" -> say(arg + " sent=" + Screens.sent + " bytes=" + Screens.bytes + " shown=" + Screens.shown + " gifs=" + Gif.all().size() + " moved=" + Gif.moved + " secret=" + PhoneUi.secret() + " glass="
					+ mc.level.players().stream().filter(p -> p != mc.player).map(p -> "" + Screens.of(p.getUUID())).toList() + " fps=" + mc.getFps() + " at=" + System.currentTimeMillis());
			case "seen" -> Store.settings.showScreen = arg.equals("on");
			case "photo" -> PhoneUi.post(friend(), "", Store.album().getFirst());
			case "dial" -> CallClient.dial(friend(), arg.equals("video"));
			case "accept" -> CallClient.accept();
			case "hangup" -> CallClient.hangup();
			case "link" -> {
				Store.Contact c = Store.book.contacts.isEmpty() ? null : Store.contact(friend());
				say(arg + " online=" + (c != null && Link.online(friend())) + " name=" + (c == null ? "-" : c.name) + " msgs=" + (c == null ? 0 : c.messages.size())
						+ " last=" + (c == null || c.messages.isEmpty() ? "-" : c.messages.getLast().text + "/" + c.messages.getLast().status + "/" + (c.messages.getLast().photo.isEmpty() ? "" : "photo"))
						+ " call=" + CallClient.state + " sent=" + CallClient.framesSent + " shown=" + CallClient.framesShown + " kB=" + CallClient.bytesSent / 1000
						+ " voice=" + heard + " Hz=" + (heard == 0 ? 0 : crossings * 50 / heard) + " slow=" + (c == null ? 0 : Link.pressure(friend()))
						+ " calls=" + Store.book.calls.size() + " missed=" + Store.book.missedCalls + " toast=" + PhoneUi.toast);
			}
			case "screen" -> {
				PhoneUi.draw();
				PhoneUi.draw(); // puts the first one on the glass
				try {
					var top = PhoneUi.ui.snapshot();
					var img = new java.awt.image.BufferedImage(top.getWidth(), top.getHeight(), java.awt.image.BufferedImage.TYPE_INT_RGB);
					var g = img.createGraphics();
					g.setColor(new java.awt.Color(0x7A8CA0));
					g.fillRect(0, 0, 960, 960);
					g.drawImage(top, 0, 0, null);
					g.dispose();
					javax.imageio.ImageIO.write(img, "png", new java.io.File(arg + ".png"));
					say("screen " + arg);
				} catch (java.io.IOException e) {
					say("ERROR " + e);
				}
			}
			case "fill" -> {
				for (String v : arg.split(" ")) Games.state.friends.computeIfAbsent(Store.book.contacts.keySet().iterator().next(), k -> new java.util.HashMap<>()).put(v.split(":")[0], Integer.parseInt(v.split(":")[1]));
			}
			case "clip" -> {
				Store.book.contacts.values().forEach(c -> say("contact " + c.name + " " + c.messages.size()));
			}
			// time of one drawing for each app, after a warm-up
			case "bench" -> {
				StringBuilder b = new StringBuilder("bench");
				for (String v : arg.split(" ")) {
					if (v.startsWith("g:")) GamesUi.open(v.substring(2));
					else PhoneUi.go(PhoneUi.App.valueOf(v));
					for (int i = 0; i < 40; i++) PhoneUi.draw();
					long t = System.nanoTime();
					for (int i = 0; i < 40; i++) PhoneUi.draw();
					b.append(" " + v + "=" + (System.nanoTime() - t) / 400_000 / 100.0 + "ms");
				}
				say(b.toString());
			}
			case "eggs" -> say("eggs " + Store.settings.secrets + " toast=" + PhoneUi.toast);
			case "say" -> {
				PhoneUi.input.setLength(0);
				PhoneUi.type(arg);
				PhoneUi.enter();
			}
			// keys and mouse through the game's own handlers
			case "keys" -> {
				for (String v : arg.split(" ")) {
					var e = new net.minecraft.client.input.KeyEvent(Integer.parseInt(v), 0, 0);
					mc.screen.keyPressed(e);
					mc.screen.keyReleased(e);
				}
			}
			// mouse button down at one point of the phone and up at another
			case "pull" -> {
				String[] v = arg.split(" ");
				for (int i = 0; i < 2; i++) {
					double[] n = window(Double.parseDouble(v[i * 2]), Double.parseDouble(v[i * 2 + 1]));
					double nx = n[0], ny = n[1];
					var b = new net.minecraft.client.input.MouseButtonEvent((nx + 1) / 2 * mc.screen.width, (1 - ny) / 2 * mc.screen.height, new net.minecraft.client.input.MouseButtonInfo(0, 0));
					if (i == 0) mc.screen.mouseClicked(b, false);
					else mc.screen.mouseReleased(b);
					PhoneUi.draw();
				}
			}
			case "where" -> say(arg + " app=" + PhoneUi.app + " game=" + GamesUi.game + " open=" + PhoneView.open() + " blocks=" + (GamesUi.blocks == null ? "-" : GamesUi.blocks.score) + " merge=" + (GamesUi.merge == null ? "-" : GamesUi.merge.score)
					+ " snake=" + (GamesUi.snake == null ? "-" : GamesUi.snake.dx + "," + GamesUi.snake.dy) + " tetro=" + (GamesUi.tetro == null ? "-" : GamesUi.tetro.score) + " paused=" + GamesUi.paused + " typed=" + PhoneUi.input);
			// a key of the game's own settings, as if pressed
			case "bind" -> net.minecraft.client.KeyMapping.click(com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM.getOrCreate(Integer.parseInt(arg)));
			// carries the race on to a distance without crashes
			case "runto" -> {
				while (GamesUi.run.way < Double.parseDouble(arg)) {
					GamesUi.run.ghost = 1;
					GamesUi.run.step(0.008);
				}
				GamesUi.run.ghost = 0;
			}
			case "race" -> say(arg + " way=" + (int) GamesUi.run.way + " lane=" + GamesUi.run.lane + " y=" + GamesUi.run.y + " roll=" + GamesUi.run.roll + " gems=" + GamesUi.run.emeralds + " over=" + GamesUi.run.over + " paused=" + GamesUi.paused);
			case "wear" -> GamesUi.worn = arg.isEmpty() ? null : Friends.skin(java.util.UUID.fromString(arg));
			case "game" -> GamesUi.open(arg);
			case "key" -> PhoneUi.key(Integer.parseInt(arg), false);
			case "release" -> {
				String[] v = arg.split(" ");
				PhoneUi.mouse(Double.parseDouble(v[0]), Double.parseDouble(v[1]));
				tap(false);
				wait = 4;
			}
			case "hover" -> {
				String[] v = arg.split(" ");
				PhoneUi.mouse(Double.parseDouble(v[0]), Double.parseDouble(v[1]));
			}
			// plays the open match for both sides, then stops before the end
			case "auto" -> {
				Games.Match m = Games.state.matches.getFirst();
				java.util.Random r = new java.util.Random(3);
				for (int i = 0; i < Integer.parseInt(arg) && Games.board(m).result() < 0; i++) Games.board(m).play(Games.board(m).think(1, r));
			}
			case "phone" -> GamesUi.follow(Games.againstPhone(arg.split(" ")[0], Integer.parseInt(arg.split(" ")[1])).id);
			case "score" -> say("record " + Games.score(arg.split(" ")[0], Integer.parseInt(arg.split(" ")[1])));
			case "challenge" -> {
				String[] v = arg.split(" ");
				Games.challenge(friend(), v[0], Boolean.parseBoolean(v[1]), v.length > 2 ? Integer.parseInt(v[2]) : 0, v.length > 3 ? Integer.parseInt(v[3]) : 0);
			}
			// presses, drags to or lets go over a square of the chess board
			case "sq" -> {
				boolean white = Games.find(GamesUi.match).first;
				for (String v : arg.split(" ")) {
					int col = v.charAt(1) - 'a', row = v.charAt(2) - '1';
					PhoneUi.mouse(4 + 19 * ((white ? col : 7 - col) + 0.5), 65 + 19 * ((white ? 7 - row : row) + 0.5));
					if (v.charAt(0) == '+') tap(true);
					else if (v.charAt(0) == '-') tap(false);
					PhoneUi.dirty();
					wait = 3;
					if (arg.indexOf(' ') > 0) {
						queue.addFirst("sq " + arg.substring(arg.indexOf(' ') + 1));
						return;
					}
				}
			}
			// known cards: bet, then player, dealer, player, dealer, ...
			case "deal" -> {
				java.util.List<Integer> l = new java.util.ArrayList<>();
				for (String v : arg.split(" ")) l.add(Integer.parseInt(v));
				for (int i = 0; i < 20; i++) l.add(10);
				int bet = l.removeFirst();
				GamesUi.jack.chips = 1000;
				GamesUi.jack.begin(bet, l);
				PhoneUi.dirty();
			}
			// a hole for a T-spin with two rows
			case "spin" -> {
				String[] rows = {"####......", "###...####", "####.#####"};
				for (int y = 0; y < 3; y++) for (int x = 0; x < 10; x++) GamesUi.tetro.set(x, 17 + y, rows[y].charAt(x) == '#' ? 1 + x % 7 : 0);
				GamesUi.tetro.spawn(2);
			}
			case "ores" -> {
				for (int i = 0; i < 16; i++) GamesUi.merge.cells[i] = i + 2;
				PhoneUi.dirty();
			}
			case "cancel" -> say("cancel " + GamesUi.cancel());
			case "draw" -> Games.draw(Games.state.matches.getFirst());
			case "clock" -> {
				Games.Match m = Games.state.matches.getFirst();
				if (!arg.isEmpty()) m.mine = Long.parseLong(arg);
				say(m.stage + " end=" + m.end + " why=" + Games.reason(m) + " outcome=" + Games.outcome(m) + " mine=" + Games.left(m, true) + " theirs=" + Games.left(m, false) + " min=" + m.minutes + "+" + m.add + " rules=" + m.rules + " draw=" + m.draw + " turn=" + Games.myTurn(m) + " planned=" + m.planned.size() + " moves=" + Chess.notation(m.moves, "NBRQK") + " record=" + java.util.Arrays.toString(Games.record(m.with, m.game)));
			}
			case "duel-accept" -> Games.accept(Games.state.matches.getFirst());
			case "duel-leave" -> Games.leave(Games.state.matches.getFirst());
			case "move" -> {
				for (String v : arg.split(" ")) say("move " + v + " " + Games.play(Games.state.matches.getFirst(), move(v)));
			}
			// what a dishonest or broken phone could send
			case "forge" -> {
				Games.Match m = Games.state.matches.getFirst();
				Friends.Head h = new Friends.Head();
				h.id = m.id;
				h.text = "moves";
				h.name = m.game;
				java.util.List<Integer> list = new java.util.ArrayList<>(m.moves);
				for (String v : arg.split(" ")) list.add(move(v));
				h.time = list.size();
				say("forge " + Friends.match(friend(), h, list));
			}
			case "match" -> GamesUi.follow(Games.state.matches.getFirst().id);
			case "unlink" -> Link.remove(friend());
			case "relink" -> {
				Store.Contact c = Store.contact(friend());
				Link.add(Vault.unb64(c.key), c.places, true, true);
			}
			case "note" -> PhoneUi.note(new PhoneUi.Note("chess", GamesUi.color("chess"), "Marco_99", PhoneUi.tr("duel.offer", Games.name("chess")), PhoneUi.App.GAMES, null, "x"));
			case "light" -> Store.settings.light = arg.equals("on");
			case "paper" -> Store.settings.wallpaper = Integer.parseInt(arg);
			case "duel" -> {
				StringBuilder b = new StringBuilder(arg + " online=" + Link.online(friend()) + " waiting=" + Games.waiting() + " notes=" + PhoneUi.notes.size() + (PhoneUi.notes.isEmpty() ? "" : " [" + PhoneUi.notes.getFirst().title() + ": " + PhoneUi.notes.getFirst().body() + "]"));
				b.append(" best=" + Games.state.best + " friends=" + Games.state.friends.values() + " rank=");
				for (Games.Place p : Games.ranking("snake")) b.append(p.name() + ":" + p.score() + " ");
				b.append(" record=");
				Games.state.record.forEach((k, v) -> b.append(k.substring(Math.max(0, k.indexOf('/'))) + java.util.Arrays.toString(v)));
				for (Games.Match m : Games.state.matches) b.append("\n   " + m.game + " " + m.stage + " end=" + m.end + " first=" + m.first + " unsent=" + m.unsent + " moves=" + m.moves + " mine=" + Games.myTurn(m) + " outcome=" + Games.outcome(m));
				say(b.toString());
			}
			case "quit" -> mc.stop();
			default -> say("? " + line);
		}
	}
}
