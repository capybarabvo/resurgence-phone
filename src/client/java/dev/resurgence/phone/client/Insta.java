package dev.resurgence.phone.client;

import com.google.gson.Gson;
import dev.resurgence.phone.ResurgencePhone;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;

/**
 * Instacraft: the posts of everybody who has the mod, friends or not, through the bridge. They are signed but not sealed.
 * Everything seen is kept here too, so the app opens also when the bridge is off; what is written meanwhile leaves later.
 */
final class Insta {
	private Insta() {}

	static final int MAX_CAPTION = 200, MAX_COMMENT = 140;
	private static final Gson GSON = new Gson();
	/** As many as the bridge keeps. */
	private static final int KEEP = 6_000;

	/** One thing that happened: post, story, like, comment, follow or delete. Phones before 4.3 leave out the kinds they do not know. */
	static final class Event {
		String kind, id, name, text, photo, target;
		UUID game;
		boolean on;
		long time;
		/** The pieces of a video; the photo is its cover then. */
		List<String> parts;
		/** Filled here from the checked signature, never trusted from the packet. */
		String author;
		boolean waiting;
	}

	static final class Out {
		String photo, packet;
		/** Of the event. */
		String id;
		/** The packet is in a file of its own, see {@link #waiting}. */
		boolean delete, file;
	}

	static final class State {
		int next;
		List<Event> events = new ArrayList<>();
		List<Out> out = new ArrayList<>();
		/** Stories already seen, and until when the activity was read. */
		Set<String> seen = new HashSet<>();
		/** Posts this player reported: they are not shown any more. */
		Set<String> hidden = new HashSet<>();
		long activity;
	}

	static final class Post {
		Event event;
		final Set<String> likes = new LinkedHashSet<>();
		final List<Event> comments = new ArrayList<>();

		boolean video() {
			return event.parts != null;
		}
	}

	static State state = new State();
	static Map<String, Post> posts = new LinkedHashMap<>();
	/** Newest first. */
	static List<Post> feed = List.of();
	/** The stories of the last day, for each author, oldest first. */
	static Map<String, List<Post>> stories = new LinkedHashMap<>();
	/** Who follows each author. */
	private static Map<String, Set<String>> followers = new java.util.HashMap<>();
	/** The last name and the account of everybody who did something here. */
	static Map<String, Event> people = new LinkedHashMap<>();
	private static final long DAY = 24 * 60 * 60 * 1000L;
	static volatile boolean reachable;
	static boolean tried;

	private static final ExecutorService NET = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Resurgence Phone instacraft");
		t.setDaemon(true);
		return t;
	});
	private static HttpClient http;
	private static long lastSync;
	private static boolean syncing;
	private static final Set<String> loading = new HashSet<>();

	static void load() {
		state = Store.read(file(), State.class, new State());
		rebuild();
	}

	/** The groups before 4.4 were in instacraft.json: they stay there and are never made public. */
	private static Path file() {
		return Store.root().resolve("instacraft-public.json");
	}

	/** Thousands of events: they are written by the other thread, from a copy. */
	private static void save() {
		State s = new State();
		s.next = state.next;
		s.events = new ArrayList<>(state.events);
		s.out = new ArrayList<>(state.out);
		s.seen = new HashSet<>(state.seen);
		s.hidden = new HashSet<>(state.hidden);
		s.activity = state.activity;
		Path to = file();
		Store.IO.execute(() -> Store.write(to, s));
	}

	static String me() {
		return Vault.b64(Vault.signPublic);
	}

	// ---- what happened, turned into posts ----

	private static void rebuild() {
		Map<String, Post> all = new LinkedHashMap<>();
		Map<String, String> commentOf = new LinkedHashMap<>();
		Map<String, Set<String>> fans = new java.util.HashMap<>();
		Map<String, Event> who = new LinkedHashMap<>();
		for (Event e : state.events) {
			if (!e.author.isEmpty()) who.put(e.author, e);
			Post on = e.target == null ? null : all.get(e.target);
			switch (e.kind) {
				case "follow" -> {
					Set<String> of = fans.computeIfAbsent(e.target, k -> new HashSet<>());
					if (e.on) of.add(e.author);
					else of.remove(e.author);
				}
				case "post", "story" -> {
					if (state.hidden.contains(e.id)) continue;
					Post p = new Post();
					p.event = e;
					all.put(e.id, p);
				}
				case "like" -> {
					if (on != null && e.on) on.likes.add(e.author);
					else if (on != null) on.likes.remove(e.author);
				}
				case "comment" -> {
					if (on != null) {
						on.comments.add(e);
						commentOf.put(e.id, e.target);
					}
				}
				case "delete" -> { // only the author can remove something, or the bridge after many reports: then there is no author
					if (on != null && (on.event.author.equals(e.author) || e.author.isEmpty())) all.remove(e.target);
					Post holder = all.get(commentOf.get(e.target));
					if (holder != null) holder.comments.removeIf(c -> c.id.equals(e.target) && (c.author.equals(e.author) || e.author.isEmpty()));
				}
				default -> { }
			}
		}
		posts = all;
		followers = fans;
		people = who;
		long now = System.currentTimeMillis();
		stories = new LinkedHashMap<>();
		all.values().stream().filter(p -> p.event.kind.equals("story") && now - p.event.time < DAY).sorted(Comparator.comparingLong(p -> p.event.time))
				.forEach(p -> stories.computeIfAbsent(p.event.author, k -> new ArrayList<>()).add(p));
		feed = all.values().stream().filter(p -> p.event.kind.equals("post")).sorted(Comparator.comparingLong((Post p) -> p.event.time).reversed()).toList();
		PhoneUi.dirty();
	}

	static boolean follows(String author) {
		return followers.getOrDefault(author, Set.of()).contains(me());
	}

	static int followers(String author) {
		return followers.getOrDefault(author, Set.of()).size();
	}

	static int following(String author) {
		return (int) followers.values().stream().filter(s -> s.contains(author)).count();
	}

	static void follow(String author) {
		Event e = event("follow", author, null);
		e.on = !follows(author);
		put(e);
	}

	/** What the others did with our posts, and who follows us; newest first. */
	static List<Event> activity() {
		List<Event> out = new ArrayList<>();
		String me = me();
		for (Event e : state.events) {
			if (e.author.equals(me) || e.target == null) continue;
			Post p = posts.get(e.target);
			if (e.kind.equals("follow") ? e.on && e.target.equals(me) : p != null && p.event.author.equals(me) && (e.kind.equals("comment") || e.kind.equals("like") && e.on)) out.add(e);
		}
		out.sort(Comparator.comparingLong((Event e) -> e.time).reversed());
		return out;
	}

	static void activityRead() {
		state.activity = System.currentTimeMillis();
		save();
	}

	static void seen(Post story) {
		if (state.seen.add(story.event.id)) save();
	}

	/** Names are free, so a second player with the same name shows a piece of the own key. */
	static String nameOf(Event e) {
		for (Event o : state.events) if (o.name.equalsIgnoreCase(e.name)) return o.author.equals(e.author) ? e.name : e.name + "-" + e.author.substring(0, 3);
		return e.name;
	}

	// ---- writing ----

	private static Event event(String kind, String target, String text) {
		Event e = new Event();
		e.kind = kind;
		e.id = Vault.b64(Vault.random(12));
		e.target = target;
		e.text = text;
		e.name = Minecraft.getInstance().getUser().getName();
		e.game = Minecraft.getInstance().getUser().getProfileId();
		e.time = System.currentTimeMillis();
		return e;
	}

	private static void put(Event e) {
		try {
			byte[] json = GSON.toJson(e).getBytes(StandardCharsets.UTF_8);
			Out o = new Out();
			o.packet = Vault.b64(Vault.join(Vault.join(Vault.signPublic, Vault.sign(json)), json));
			o.id = e.id;
			state.out.add(o);
		} catch (GeneralSecurityException x) {
			ResurgencePhone.LOG.warn("Cannot sign the post", x);
			return;
		}
		e.author = me();
		e.waiting = true;
		state.events.add(e);
		rebuild();
		save();
		lastSync = 0;
	}

	static boolean publish(BufferedImage image, String caption, boolean story) {
		return publish(image, caption, story, null);
	}

	private static boolean publish(BufferedImage image, String caption, boolean story, List<String> parts) {
		try {
			BufferedImage small = Pictures.fit(image, 960, 960);
			byte[] jpeg = Pictures.toJpeg(small, 0.85F);
			if (jpeg.length > 380_000) jpeg = Pictures.toJpeg(small, 0.4F);
			if (jpeg.length > 400_000) return false;
			Event e = event(story ? "story" : "post", null, caption);
			e.parts = parts;
			e.photo = HexFormat.of().formatHex(Vault.sha(jpeg));
			Store.putPhoto(file(e.photo), small, jpeg);
			Out o = new Out();
			o.photo = e.photo;
			o.packet = Vault.b64(jpeg);
			state.out.add(o);
			put(e);
			return true;
		} catch (IOException e) {
			ResurgencePhone.LOG.warn("Cannot publish", e);
			return false;
		}
	}

	/** Shrinks the video on another thread, then posts it. The result is told with a message on the screen. */
	static void publishVideo(String name, BufferedImage cover, String caption, boolean story) {
		State s = state;
		Path from = Store.videoDir().resolve(name), dir = waiting();
		Thread t = new Thread(() -> {
			try {
				byte[] all = Clip.pack(from);
				List<Out> out = new ArrayList<>();
				List<String> parts = new ArrayList<>();
				Files.createDirectories(dir);
				for (int at = 0; at < all.length; at += Clip.PART) {
					byte[] part = Arrays.copyOfRange(all, at, Math.min(all.length, at + Clip.PART));
					Out o = new Out();
					o.photo = HexFormat.of().formatHex(Vault.sha(part));
					o.file = true;
					Files.write(dir.resolve(o.photo), part);
					out.add(o);
					parts.add(o.photo);
				}
				Clip.unpack(all, film(parts.getFirst()));
				Minecraft.getInstance().execute(() -> {
					if (state != s) return;
					state.out.addAll(out);
					boolean ok = publish(cover, caption, story, parts);
					PhoneUi.toast(PhoneUi.tr(!ok ? "send_failed" : reachable ? "insta.published" : "insta.later"));
				});
			} catch (IOException | RuntimeException e) {
				ResurgencePhone.LOG.warn("Cannot publish the video", e);
				Minecraft.getInstance().execute(() -> PhoneUi.toast(PhoneUi.tr("send_failed")));
			}
		}, "Resurgence Phone clip");
		t.setDaemon(true);
		t.start();
	}

	/** The pieces of videos that have not left yet. */
	private static Path waiting() {
		return Store.root().resolve("instacraft-out");
	}

	private static String filmName(String part) {
		return "ig_" + part + ".avi";
	}

	private static Path film(String part) {
		return Store.videoDir().resolve(filmName(part));
	}

	static void like(Post p) {
		Event e = event("like", p.event.id, null);
		e.on = !p.likes.contains(me());
		put(e);
	}

	static void comment(Post p, String text) {
		put(event("comment", p.event.id, text));
	}

	static void delete(Post p) {
		put(event("delete", p.event.id, null));
		drop(p.event, true);
		save();
	}

	/** Hides a post of somebody else here, and tells the bridge: after a few reports it goes away for everybody. */
	static void report(Post p) {
		state.hidden.add(p.event.id);
		drop(p.event, false);
		rebuild();
		save();
		NET.execute(() -> {
			try {
				int code = call("POST", "/v3/public/report/" + p.event.id, new byte[0], null).statusCode();
				if (code != 200) ResurgencePhone.LOG.debug("Report answered {}", code);
			} catch (IOException | RuntimeException e) {
				ResurgencePhone.LOG.debug("Report not sent", e);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		});
	}

	/** Takes the pictures of a post away from here, and from the bridge when they are ours. */
	private static void drop(Event e, boolean mine) {
		List<String> all = new ArrayList<>(e.parts == null ? List.of() : e.parts);
		if (e.parts != null) Store.deletePhoto(filmName(e.parts.getFirst()));
		all.add(e.photo);
		Store.deletePhoto(file(e.photo));
		if (mine) for (String photo : all) {
			Out o = new Out();
			o.photo = photo;
			o.delete = true;
			state.out.add(o);
		}
	}

	/** Stories last one day, also on the bridge. */
	private static void expire() {
		long old = System.currentTimeMillis() - DAY;
		List<Event> over = state.events.stream().filter(e -> e.kind.equals("story") && e.time < old && !e.waiting).toList();
		if (over.isEmpty()) return;
		for (Event e : over) {
			drop(e, e.author.equals(me()));
			state.seen.remove(e.id);
		}
		state.events.removeAll(over);
		rebuild();
		save();
	}

	// ---- photos ----

	private static String file(String photo) {
		return "ig_" + photo + ".jpg";
	}

	static String fileOf(Post p) {
		return file(p.event.photo);
	}

	/** Returns the photo, or null while it is on its way. */
	static BufferedImage photo(Post p) {
		String id = p.event.photo, name = file(id);
		if (Store.exists(name)) return Store.photo(name);
		if (!reachable || !loading.add(id)) return null;
		NET.execute(() -> {
			boolean ok = false;
			try {
				HttpResponse<byte[]> r = call("GET", "/v3/public/photo/" + id, new byte[0], null);
				byte[] d = r.body();
				if (r.statusCode() == 200 && HexFormat.of().formatHex(Vault.sha(d)).equals(id)) {
					BufferedImage img = Pictures.fromJpeg(d, 1024);
					Minecraft.getInstance().execute(() -> {
						Store.putPhoto(name, img, d);
						loading.remove(id);
						PhoneUi.dirty();
					});
					ok = true;
				}
			} catch (Exception e) {
				ResurgencePhone.LOG.debug("Photo not loaded", e);
			}
			if (!ok) Minecraft.getInstance().execute(() -> retry(id));
		});
		return null;
	}

	private static final Set<String> LOADING = new HashSet<>();

	/** The name of the video for {@link Film}, or null while it is on its way. */
	static String video(Post p) {
		List<String> parts = p.event.parts;
		String first = parts.getFirst();
		if (Files.isRegularFile(film(first))) return filmName(first);
		if (!reachable || !LOADING.add(first)) return null;
		Thread t = new Thread(() -> {
			boolean ok = false;
			try {
				ByteArrayOutputStream all = new ByteArrayOutputStream();
				for (String id : parts) {
					HttpResponse<byte[]> r = call("GET", "/v3/public/photo/" + id, new byte[0], null);
					byte[] d = r.body();
					if (r.statusCode() != 200 || !HexFormat.of().formatHex(Vault.sha(d)).equals(id)) throw new IOException("Piece of video missing: " + r.statusCode());
					all.write(d);
				}
				Clip.unpack(all.toByteArray(), film(first));
				ok = true;
			} catch (Exception e) {
				ResurgencePhone.LOG.debug("Video not loaded", e);
			}
			boolean good = ok;
			Minecraft.getInstance().execute(() -> {
				if (good) LOADING.remove(first);
				else LATER.put(first, System.currentTimeMillis() + 15_000);
				PhoneUi.dirty();
			});
		}, "Resurgence Phone clip");
		t.setDaemon(true);
		t.start();
		return null;
	}

	private static final Map<String, Long> LATER = new LinkedHashMap<>();

	private static void retry(String id) {
		LATER.put(id, System.currentTimeMillis() + 15_000);
	}

	// ---- network ----

	private static HttpResponse<byte[]> call(String method, String path, byte[] body, String owner) throws IOException, InterruptedException {
		if (http == null) http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(Bridge.base() + path)).timeout(Duration.ofSeconds(20))
				.method(method, body.length == 0 ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
		if (!method.equals("GET")) Account.sign(b);
		if (owner != null) b.header("X-Owner", owner);
		HttpResponse<java.io.InputStream> r = http.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
		try (java.io.InputStream in = r.body()) {
			byte[] all = in.readNBytes(3_000_000);
			return new Answer(r, all);
		}
	}

	/** The response with its body already read, never more than a fixed size. */
	private record Answer(HttpResponse<?> from, byte[] body) implements HttpResponse<byte[]> {
		public int statusCode() { return from.statusCode(); }
		public HttpRequest request() { return from.request(); }
		public java.util.Optional<HttpResponse<byte[]>> previousResponse() { return java.util.Optional.empty(); }
		public java.net.http.HttpHeaders headers() { return from.headers(); }
		public java.util.Optional<javax.net.ssl.SSLSession> sslSession() { return from.sslSession(); }
		public URI uri() { return from.uri(); }
		public HttpClient.Version version() { return from.version(); }
	}

	/** Known only to this phone; the bridge keeps its hash and so accepts a deletion only from here. */
	private static String owner(String photo) {
		return HexFormat.of().formatHex(Vault.mac(Vault.signKey.getEncoded(), photo.getBytes(StandardCharsets.US_ASCII)));
	}

	private static String hash(String s) {
		return HexFormat.of().formatHex(Vault.sha(s.getBytes(StandardCharsets.US_ASCII)));
	}

	static void tick() {
		if (!Account.open || syncing) return;
		long now = System.currentTimeMillis();
		LATER.entrySet().removeIf(e -> e.getValue() < now && (loading.remove(e.getKey()) | LOADING.remove(e.getKey())));
		boolean watching = PhoneView.open() && PhoneUi.insta();
		if (now - lastSync < (watching ? 8_000 : 90_000)) return;
		lastSync = now;
		expire();
		syncing = true;
		State s = state;
		List<Out> out = Account.known() ? List.copyOf(s.out) : List.of(); // before that the bridge refuses everything
		int after = s.next;
		NET.execute(() -> sync(s, out, after));
	}

	private static void sync(State s, List<Out> out, int after) {
		List<Out> gone = new ArrayList<>(), refused = new ArrayList<>();
		List<Event> fresh = new ArrayList<>();
		int next = after;
		boolean ok = false, more = false;
		try {
			for (Out o : out) {
				// lost here: nobody can send it any more
				if (o.file && !Files.isRegularFile(waiting().resolve(o.photo))) {
					gone.add(o);
					continue;
				}
				int code = o.delete ? call("DELETE", "/v3/public/photo/" + o.photo, new byte[0], owner(o.photo)).statusCode()
						: o.photo != null ? call("POST", "/v3/public/photo/" + o.photo, o.file ? Files.readAllBytes(waiting().resolve(o.photo)) : Vault.unb64(o.packet), hash(owner(o.photo))).statusCode()
						: call("POST", "/v3/public/events", Vault.unb64(o.packet), null).statusCode();
				// a full bridge (507) or too many requests (429) can change: keep it and try again; what was signed with an older identity never passes
				if (o.id != null && (code == 400 || code == 403 || code == 413) || o.delete && code == 403) refused.add(o);
				else if (code != 200) throw new IOException("Bridge answered " + code);
				gone.add(o);
				if (o.file) Files.deleteIfExists(waiting().resolve(o.photo));
			}
			HttpResponse<byte[]> r = call("GET", "/v3/public/events?after=" + after, new byte[0], null);
			if (r.statusCode() != 200) throw new IOException("Bridge answered " + r.statusCode());
			ByteBuffer b = ByteBuffer.wrap(r.body());
			while (b.remaining() >= 8) {
				next = b.getInt();
				byte[] packet = new byte[Math.clamp(b.getInt(), 0, b.remaining())];
				b.get(packet);
				Event e = open(packet);
				if (e != null) fresh.add(e);
			}
			more = next > after;
			ok = true;
		} catch (IOException | RuntimeException e) {
			ResurgencePhone.LOG.debug("Bridge not reachable", e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		int cursor = next;
		boolean good = ok, again = more;
		Minecraft.getInstance().execute(() -> {
			syncing = false;
			if (state != s) return;
			tried = true;
			if (reachable != good) PhoneUi.dirty();
			reachable = good;
			s.out.removeAll(gone);
			for (Out o : refused) if (s.events.removeIf(e -> e.waiting && e.id.equals(o.id))) PhoneUi.toast(PhoneUi.tr("insta.refused"));
			boolean first = s.next == 0;
			s.next = cursor;
			if (again) lastSync = 0;
			for (Event e : fresh) take(s, e, first);
			while (s.events.size() > KEEP) {
				Event old = s.events.removeFirst();
				if (old.photo != null) drop(old, false);
			}
			if (!fresh.isEmpty() || !gone.isEmpty() || cursor != after) {
				rebuild();
				save();
			}
		});
	}

	private static void take(State s, Event e, boolean first) {
		for (Event o : s.events) {
			if (o.id.equals(e.id)) {
				if (o.author.equals(e.author)) o.waiting = false;
				return;
			}
		}
		s.events.add(e);
		if (e.kind.equals("delete")) for (Event o : s.events) {
			if (o.photo != null && o.id.equals(e.target) && (o.author.equals(e.author) || e.author.isEmpty())) drop(o, false);
		}
		if (first || e.author.equals(me())) return;
		if (e.kind.equals("follow") && e.on && e.target.equals(me())) PhoneUi.instaNotice(e.name, PhoneUi.tr("insta.follows_you"));
		Post p = e.target == null ? null : posts.get(e.target);
		if (p != null && p.event.author.equals(me()) && (e.kind.equals("comment") || e.kind.equals("like") && e.on)) {
			PhoneUi.instaNotice(e.name, e.kind.equals("like") ? PhoneUi.tr("insta.liked") : e.text);
		}
	}

	private static Event open(byte[] d) {
		try {
			byte[] author = Arrays.copyOf(d, 32), json = Arrays.copyOfRange(d, 96, d.length);
			Event e = GSON.fromJson(new String(json, StandardCharsets.UTF_8), Event.class);
			boolean gone = "gone".equals(e.kind);
			if (gone ? !Arrays.equals(d, 0, 96, new byte[96], 0, 96) : !Vault.verify(author, json, Arrays.copyOfRange(d, 32, 96))) return null;
			if (gone) e.kind = "delete";
			if (e.kind == null || e.id == null || e.id.length() > 40) return null;
			boolean post = e.kind.equals("post") || e.kind.equals("story");
			if (post && (e.photo == null || !e.photo.matches("[0-9a-f]{64}"))) return null;
			if (!post) e.parts = null;
			if (e.parts != null && (e.parts.isEmpty() || e.parts.size() > Clip.MAX_PARTS || e.parts.stream().anyMatch(x -> x == null || !x.matches("[0-9a-f]{64}")))) return null;
			if (e.kind.equals("follow") && (e.target == null || e.target.length() > 60)) return null;
			if (e.kind.equals("delete") && e.target == null) return null;
			if (!post) e.photo = null;
			e.author = gone ? "" : Vault.b64(author);
			e.name = Friends.name(e.name);
			e.text = Friends.clean(e.text, MAX_CAPTION);
			e.time = Math.min(e.time, System.currentTimeMillis());
			e.waiting = false;
			return e;
		} catch (RuntimeException e) {
			return null;
		}
	}
}
