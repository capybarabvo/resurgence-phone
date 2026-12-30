package dev.resurgence.phone.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.resurgence.phone.ResurgencePhone;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

/** Everything the phone remembers on this computer. The address book is the same on every server. */
public final class Store {
	private Store() {}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final int MAX_MESSAGES = 300, MAX_CALLS = 60;
	/** Single thread, so files are written in order. */
	public static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Resurgence Phone files");
		t.setDaemon(true);
		return t;
	});

	public static final class Settings {
		public int wallpaper = 0, accent = 0, quality = 1;
		public String wallpaperPhoto = "";
		public boolean ringtone = true, silent = false, grid = true, light = false, seasons = true;
		public List<String> secrets = new ArrayList<>();
		/** Local port of the direct link; chosen the first time and then kept. */
		public int port;
		/** Another bridge instead of the one of the mod; empty for that one. */
		public String bridge = "";
		/** Somebody may have our code, so requests can come. */
		public boolean codeGiven;
		public boolean videoSound = true;
		/** Volume of videos, in percent of the one of the game. */
		public int media = 100;
		/** The code is asked each time the phone was locked, not only once. */
		public boolean lockEach;
		public int handHints;
		/** Names of the devices for the voice, empty for the ones of the system, and the strength of the microphone in percent. */
		public String microphone = "", speaker = "";
		public int boost = 100;
		/** What to do with a new version of the mod, see {@link Updates}, and the one that is not wanted. */
		public int updates;
		public String skipped = "";
		/** Which phone it is, see {@link Phones}. */
		public String model = "";
		/** The letters of the phone, see {@link SmoothFont}; empty for the usual ones. */
		public String font = "";
		/** Colours of its back and frame, 0 for the ones of the model. */
		public int back, frame;
		/** The voice of the AI, empty for the usual one of the language, with its tone and speed in percent; and if it speaks by itself. */
		public String aiVoice = "";
		public int aiTone = 100, aiSpeed = 100;
		public boolean aiSpeaks = true;
		/** The music of CrafTunes comes from the app of Spotify on this computer, and the phone only commands it. */
		public boolean musicPc;
		/** The friends who are near see the screen on the phone in the hand, but nothing private. */
		public boolean showScreen = true;
		/** The browser searches with Bing instead of Google. */
		public boolean bing;
		/** A video that YouTube stops goes on in a window without asking. */
		public boolean tubeWindow;
	}

	public static final class Message {
		public boolean mine;
		public String id = "", text = "", photo = "";
		public long time;
		/** 0 delivered, 1 waiting, 2 failed, 3 sending. */
		public int status;
		/** In a group: who wrote it, or who does not have it yet when it is ours. */
		public String from;
		public List<String> missing;
	}

	/** Somebody known only by the key: a request, or a member of a group. */
	public static final class Member {
		public String name = "", key = "";
		public UUID game;
		public long time;
		/** As in {@link Contact}, once we have met. */
		public int phone;
	}

	public static final class Group {
		public String id = "", name = "", owner = "";
		/** The others, without this player. */
		public Map<String, Member> members = new LinkedHashMap<>();
		public List<Message> messages = new ArrayList<>();
		public int unread;
		/** Grows at every change made by the owner. */
		public long version;
		/** Closed by the owner, or we were taken out: it can only be read. */
		public boolean over;
	}

	public static final class Contact {
		public String name = "", key = "";
		/** Minecraft account, only for the face and the phone in hand. */
		public UUID game;
		public List<String> places = new ArrayList<>();
		public int unread;
		/** What the friend's phone can do: 0 before the groups, 1 with them, 2 with matches on time, 3 with GIFs and the screen on the phone in the hand. */
		public int phone;
		public List<Message> messages = new ArrayList<>();
	}

	public static final class CallEntry {
		public String id = "", name = "";
		/** Set for the call of a group; the id is empty then. */
		public String group;
		public boolean outgoing, missed, video;
		public long time;
		public int seconds;
	}

	public static final class Book {
		public Map<String, Contact> contacts = new LinkedHashMap<>();
		public List<CallEntry> calls = new ArrayList<>();
		public int missedCalls;
		public Map<String, Group> groups = new LinkedHashMap<>();
		/** Requests: ours without an answer, and those of others. */
		public Map<String, Member> asked = new LinkedHashMap<>(), asking = new LinkedHashMap<>();
	}

	public static Settings settings = new Settings();
	public static Book book = new Book();
	private static final Map<String, BufferedImage> THUMBS = new HashMap<>();
	private static final Map<String, Boolean> ON_DISK = new HashMap<>();
	private static List<String> album;

	private static Path root;

	/** The data of this Minecraft account, the same for every version and modpack on this computer. Asked only after the game has started. */
	// shortcut: two games open together with the same account overwrite each other's files, add a lock if that becomes common
	static Path root() {
		if (root == null) {
			Path old = moveIn(FabricLoader.getInstance().getGameDir());
			UUID player = Minecraft.getInstance().getUser().getProfileId();
			try {
				root = bringIn(old, Path.of(System.getProperty("user.home"), ".resurgence-phone", "players"), player);
			} catch (IOException | RuntimeException e) {
				ResurgencePhone.LOG.error("Cannot use the shared folder, the data stay in the folder of the game", e);
				root = old;
			}
		}
		return root;
	}

	/** The folder of this installation of the game, for what cannot be shared. */
	static Path here() {
		return FabricLoader.getInstance().getGameDir().resolve("resurgence-phone");
	}

	/** Which folders of games were already read, and for which account: an identity never goes to a second one. */
	private static final class Folders {
		Map<String, String> read = new LinkedHashMap<>();
	}

	/** Copies the data of one installation into the shared folder, the first time, or adds them to what is there. The old folder stays as it was. */
	static Path bringIn(Path old, Path players, UUID player) throws IOException {
		Path mine = players.resolve(player.toString()), list = players.resolve("folders.json");
		Files.createDirectories(mine);
		String here = old.toAbsolutePath().normalize().toString();
		Folders folders = read(list, Folders.class, new Folders());
		if (folders.read.containsKey(here) || !Files.isRegularFile(old.resolve("identity.json"))) return mine;
		if (!Files.exists(mine.resolve("identity.json"))) {
			try (var files = Files.list(old)) {
				for (Path p : (Iterable<Path>) files::iterator) {
					String n = p.getFileName().toString();
					if (n.endsWith(".json") && !n.equals("identity.json") && !n.equals("instacraft.json")) Files.copy(p, mine.resolve(n), StandardCopyOption.REPLACE_EXISTING);
				}
			}
			// last: with it the copy is complete, without it the next start does it again
			Path half = mine.resolve("identity.json.part");
			Files.copy(old.resolve("identity.json"), half, StandardCopyOption.REPLACE_EXISTING);
			Files.move(half, mine.resolve("identity.json"), StandardCopyOption.REPLACE_EXISTING);
		} else {
			merge(old, mine);
		}
		folders.read.put(here, player.toString());
		write(list, folders);
		IO.execute(() -> {
			for (String dir : List.of("photos", "videos")) pictures(old.resolve(dir), mine.resolve(dir));
			Minecraft.getInstance().execute(() -> {
				album = null;
				ON_DISK.clear();
				THUMBS.clear();
				PhoneUi.dirty();
			});
		});
		ResurgencePhone.LOG.info("The data of this phone are now in the folder of the player");
		return mine;
	}

	private static void pictures(Path from, Path to) {
		if (!Files.isDirectory(from)) return;
		try (var files = Files.list(from)) {
			Files.createDirectories(to);
			for (Path p : (Iterable<Path>) files::iterator) {
				Path target = to.resolve(p.getFileName().toString());
				if (Files.isRegularFile(p) && !Files.exists(target)) Files.copy(p, target);
			}
		} catch (IOException | java.io.UncheckedIOException e) {
			ResurgencePhone.LOG.warn("Cannot copy the pictures", e);
		}
	}

	/** A second installation had a phone of its own: its friends know another key, so they are asked again. */
	private static void merge(Path old, Path mine) {
		Book there = read(old.resolve("book.json"), Book.class, new Book());
		Book here = read(mine.resolve("book.json"), Book.class, new Book());
		askAgain(here, there.contacts);
		write(mine.resolve("book.json"), here);
		Games.State a = read(mine.resolve("games.json"), Games.State.class, new Games.State()), b = read(old.resolve("games.json"), Games.State.class, new Games.State());
		b.best.forEach((game, score) -> a.best.merge(game, score, Math::max));
		write(mine.resolve("games.json"), a);
	}

	static void askAgain(Map<String, Contact> friends) {
		askAgain(book, friends);
	}

	private static void askAgain(Book to, Map<String, Contact> friends) {
		friends.forEach((id, c) -> {
			Contact known = to.contacts.get(id);
			if (known != null) {
				if (known.messages.isEmpty()) known.messages = c.messages;
			} else if (!c.key.isEmpty() && !to.asked.containsKey(id)) {
				Member m = new Member();
				m.name = c.name;
				m.key = c.key;
				m.game = c.game;
				m.time = System.currentTimeMillis();
				to.asked.put(id, m);
			}
		});
	}

	/** The mod was called Echofono before: brings identity, friends and photos along and leaves the old folder untouched. */
	static Path moveIn(Path game) {
		Path now = game.resolve("resurgence-phone"), before = game.resolve("echofono"), half = game.resolve("resurgence-phone.part");
		if (Files.exists(now) || !Files.isDirectory(before)) return now;
		try (var files = Files.walk(before)) {
			for (Path p : (Iterable<Path>) files::iterator) {
				Path to = half.resolve(before.relativize(p).toString());
				if (Files.isDirectory(p)) Files.createDirectories(to);
				else Files.copy(p, to, StandardCopyOption.REPLACE_EXISTING);
			}
			Files.move(half, now);
			ResurgencePhone.LOG.info("Copied the data of the old phone to {}", now.getFileName());
			return now;
		} catch (IOException | java.io.UncheckedIOException e) {
			ResurgencePhone.LOG.error("Cannot copy the data of the old phone, using it where it is", e);
			return before;
		}
	}

	public static Path photoDir() {
		return root().resolve("photos");
	}

	static Path videoDir() {
		return root().resolve("videos");
	}

	static boolean isVideo(String name) {
		return name.endsWith(".avi");
	}

	private static Path file(String name) {
		return (isVideo(name) ? videoDir() : photoDir()).resolve(name);
	}

	/** The cover of a video, or a photo. */
	private static BufferedImage load(String name) throws IOException {
		return Gif.is(name) ? Gif.cover(Files.readAllBytes(file(name))) : isVideo(name) ? Film.cover(file(name)) : Pictures.fromJpeg(Files.readAllBytes(file(name)), 2048);
	}

	static void newVideo(String name, BufferedImage cover) {
		THUMBS.put(name, cover);
		album().remove(name);
		album().addFirst(name);
	}

	static void loadSettings() {
		settings = read(root().resolve("settings.json"), Settings.class, new Settings());
	}

	static void saveSettings() {
		write(root().resolve("settings.json"), settings);
	}

	static void openBook() {
		book = read(root().resolve("book.json"), Book.class, new Book());
		book.contacts.values().removeIf(c -> c.key.isEmpty());
	}

	static void saveBook() {
		write(root().resolve("book.json"), book);
	}

	static Vault.Identity readIdentity() {
		return read(root().resolve("identity.json"), Vault.Identity.class, null);
	}

	static void writeIdentity(Vault.Identity id) {
		write(root().resolve("identity.json"), id);
	}

	static <T> T read(Path file, Class<T> type, T fallback) {
		if (!Files.isRegularFile(file)) return fallback;
		try (Reader r = Files.newBufferedReader(file)) {
			T value = GSON.fromJson(r, type);
			return value == null ? fallback : value;
		} catch (Exception e) {
			ResurgencePhone.LOG.warn("Cannot read {}, starting empty", file.getFileName(), e);
			return fallback;
		}
	}

	static void write(Path file, Object value) {
		String json = GSON.toJson(value);
		IO.execute(() -> {
			try {
				Files.createDirectories(file.getParent());
				Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
				try (Writer w = Files.newBufferedWriter(tmp)) {
					w.write(json);
				}
				Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
			} catch (IOException e) {
				ResurgencePhone.LOG.warn("Cannot write {}", file.getFileName(), e);
			}
		});
	}

	/** The contact, or null when it was removed. */
	public static Contact contact(UUID id) {
		return book.contacts.get(id.toString());
	}

	public static void addMessage(List<Message> all, Message m) {
		all.add(m);
		while (all.size() > MAX_MESSAGES) all.removeFirst();
		saveBook();
	}

	/** Name of a friend, or of somebody met in a group. */
	static String nameOf(UUID id) {
		Contact c = contact(id);
		if (c != null) return c.name;
		for (Group g : book.groups.values()) if (g.members.containsKey(id.toString())) return g.members.get(id.toString()).name;
		return "?";
	}

	/** Minecraft account of a friend or of a member of a group; null when it is not known. */
	static UUID gameOf(UUID id) {
		Contact c = contact(id);
		if (c != null) return c.game;
		for (Group g : book.groups.values()) if (g.members.containsKey(id.toString())) return g.members.get(id.toString()).game;
		return null;
	}

	/** True for the friends and for who shares a group with us. */
	static boolean known(UUID id) {
		return contact(id) != null || book.groups.values().stream().anyMatch(g -> !g.over && g.members.containsKey(id.toString()));
	}

	public static void addCall(CallEntry e) {
		book.calls.addFirst(e);
		while (book.calls.size() > MAX_CALLS) book.calls.removeLast();
		if (e.missed) book.missedCalls++;
		saveBook();
	}

	// ---- photos ----

	/** File names, newest first. Received pictures start with "in_" and stay out of the album until saved. */
	/** Photos and videos have the time in the name. */
	public static List<String> album() {
		if (album == null) {
			album = new ArrayList<>();
			for (Path dir : List.of(photoDir(), videoDir())) if (Files.isDirectory(dir)) {
				try (var files = Files.list(dir)) {
					files.map(p -> p.getFileName().toString()).filter(n -> (n.endsWith(".jpg") || isVideo(n)) && n.startsWith("echo_")).forEach(album::add);
				} catch (IOException e) {
					ResurgencePhone.LOG.warn("Cannot list photos", e);
				}
			}
			album.sort(Comparator.reverseOrder());
		}
		return album;
	}

	/** Saves a picture and returns its name. The picture is available at once through {@link #photo}. */
	public static String savePhoto(BufferedImage image, String prefix, float quality) {
		String name = prefix + System.currentTimeMillis() + ".jpg";
		THUMBS.put(name, image);
		if (!prefix.startsWith("in_")) album().addFirst(name);
		IO.execute(() -> {
			try {
				Files.createDirectories(photoDir());
				Files.write(photoDir().resolve(name), Pictures.toJpeg(image, quality));
			} catch (IOException e) {
				ResurgencePhone.LOG.warn("Cannot save photo", e);
			}
		});
		return name;
	}

	/** True when the picture is in memory or on disk. The disk is asked once for each name. */
	static boolean exists(String name) {
		return THUMBS.get(name) != null || ON_DISK.computeIfAbsent(name, n -> Files.isRegularFile(photoDir().resolve(n)));
	}

	/** Keeps a picture under a fixed name, outside the album. */
	static void putPhoto(String name, BufferedImage image, byte[] jpeg) {
		THUMBS.put(name, image);
		ON_DISK.put(name, true);
		IO.execute(() -> {
			try {
				Files.createDirectories(photoDir());
				Files.write(photoDir().resolve(name), jpeg);
			} catch (IOException e) {
				ResurgencePhone.LOG.warn("Cannot save picture", e);
			}
		});
	}

	/** Reads the picture from memory or from disk, then continues on the game thread. */
	static void withPhoto(String name, Consumer<BufferedImage> then, Runnable missing) {
		BufferedImage ready = THUMBS.get(name);
		if (ready != null) {
			then.accept(ready);
			return;
		}
		IO.execute(() -> {
			try {
				BufferedImage img = load(name);
				Minecraft.getInstance().execute(() -> then.accept(img));
			} catch (IOException e) {
				Minecraft.getInstance().execute(missing);
			}
		});
	}

	public static void deletePhoto(String name) {
		album().remove(name);
		THUMBS.remove(name);
		ON_DISK.remove(name);
		IO.execute(() -> {
			try {
				Files.deleteIfExists(file(name));
			} catch (IOException e) {
				ResurgencePhone.LOG.warn("Cannot delete photo", e);
			}
		});
	}

	/** Returns the picture, or null while it is loading or when it is missing. */
	public static BufferedImage photo(String name) {
		if (THUMBS.containsKey(name)) return THUMBS.get(name);
		if (name.isEmpty() || name.contains("/") || name.contains("\\")) return null;
		if (THUMBS.size() > 80) THUMBS.clear();
		THUMBS.put(name, null);
		IO.execute(() -> {
			try {
				BufferedImage img = load(name);
				Minecraft.getInstance().execute(() -> {
					THUMBS.put(name, img);
					PhoneUi.dirty();
				});
			} catch (IOException e) {
				ResurgencePhone.LOG.debug("Photo {} not readable", name);
			}
		});
		return null;
	}
}
