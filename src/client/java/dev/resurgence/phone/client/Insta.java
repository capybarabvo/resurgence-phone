package dev.resurgence.phone.client;

import com.google.gson.Gson;
import dev.resurgence.phone.ResurgencePhone;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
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
 * Instacraft: posts shared by a group through a bridge of its own. The bridge only sees sealed packets.
 * Everything seen is kept here too, so the app opens also when the bridge is off; what is written meanwhile leaves later.
 */
final class Insta {
	private Insta() {}

	static final int MAX_CAPTION = 200, MAX_COMMENT = 140;
	private static final Gson GSON = new Gson();
	private static final byte[] AAD = "echofono insta 1".getBytes(StandardCharsets.US_ASCII);

	/** One thing that happened: post, like, comment or delete. */
	static final class Event {
		String kind, id, name, text, photo, target;
		UUID game;
		boolean on;
		long time;
		/** Filled here from the checked signature, never trusted from the packet. */
		String author;
		boolean waiting;
	}

	static final class Out {
		String photo, packet;
		boolean delete;
	}

	static final class State {
		String url, token, key;
		/** The group is on the bridge of the mod, which knows it by its token. */
		boolean cloud;
		int next, unreadable;
		List<Event> events = new ArrayList<>();
		List<Out> out = new ArrayList<>();
	}

	static final class Post {
		Event event;
		final Set<String> likes = new LinkedHashSet<>();
		final List<Event> comments = new ArrayList<>();
	}

	static State state = new State();
	static Map<String, Post> posts = new LinkedHashMap<>();
	/** Newest first. */
	static List<Post> feed = List.of();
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
		state = Store.read(Store.root().resolve("instacraft.json"), State.class, new State());
		rebuild();
	}

	private static void save() {
		Store.write(Store.root().resolve("instacraft.json"), state);
	}

	static boolean joined() {
		return state.url != null;
	}

	static String me() {
		return Vault.b64(Vault.signPublic);
	}

	/** Bridge link: starts a new group. Invite: joins the group of a friend. */
	static boolean join(String text) {
		String s = text.strip();
		State next = new State();
		try {
			if (s.startsWith("INSTA1-")) {
				State in = GSON.fromJson(new String(Vault.unb64(s.substring(7)), StandardCharsets.UTF_8), State.class);
				next.url = in.url;
				next.token = in.token;
				next.key = in.key;
				next.cloud = in.cloud;
			} else {
				URI u = URI.create(s);
				next.url = u.getScheme() + "://" + u.getAuthority();
				next.token = u.getFragment();
				next.key = Vault.b64(Vault.random(32));
			}
			URI u = URI.create(next.url);
			if (!("http".equals(u.getScheme()) || "https".equals(u.getScheme())) || u.getHost() == null || !next.token.matches("[A-Za-z0-9_-]{16,80}")
					|| Vault.unb64(next.key).length != 32) return false;
		} catch (RuntimeException e) {
			return false;
		}
		state = next;
		lastSync = 0;
		tried = false;
		rebuild();
		save();
		return true;
	}

	/** A new group on the bridge of the mod: nobody has to keep a computer on. */
	static void create() {
		State next = new State();
		next.url = Bridge.base();
		next.cloud = true;
		next.token = Vault.b64(Vault.random(32));
		next.key = Vault.b64(Vault.random(32));
		state = next;
		lastSync = 0;
		tried = false;
		rebuild();
		save();
	}

	static String invite() {
		State s = new State();
		s.url = state.url;
		s.token = state.token;
		s.key = state.key;
		s.cloud = state.cloud;
		s.events = null;
		s.out = null;
		return "INSTA1-" + Vault.b64(GSON.toJson(s).getBytes(StandardCharsets.UTF_8));
	}

	static void leave() {
		state = new State();
		reachable = false;
		rebuild();
		save();
	}

	// ---- what happened, turned into posts ----

	private static void rebuild() {
		Map<String, Post> all = new LinkedHashMap<>();
		Map<String, String> commentOf = new LinkedHashMap<>();
		for (Event e : state.events) {
			Post on = e.target == null ? null : all.get(e.target);
			switch (e.kind) {
				case "post" -> {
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
				case "delete" -> { // only the author can remove something
					if (on != null && on.event.author.equals(e.author)) all.remove(e.target);
					Post holder = all.get(commentOf.get(e.target));
					if (holder != null) holder.comments.removeIf(c -> c.id.equals(e.target) && c.author.equals(e.author));
				}
				default -> { }
			}
		}
		posts = all;
		feed = all.values().stream().sorted(Comparator.comparingLong((Post p) -> p.event.time).reversed()).toList();
		PhoneUi.dirty();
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
			byte[] json = GSON.toJson(e).getBytes(StandardCharsets.UTF_8), key = Vault.unb64(state.key), nonce = Vault.random(12);
			byte[] inner = Vault.join(Vault.join(Vault.signPublic, Vault.sign(signed(json))), json);
			Out o = new Out();
			o.packet = Vault.b64(Vault.join(nonce, Vault.seal(key, nonce, AAD, inner)));
			state.out.add(o);
		} catch (GeneralSecurityException x) {
			ResurgencePhone.LOG.warn("Cannot seal the post", x);
			return;
		}
		e.author = me();
		e.waiting = true;
		state.events.add(e);
		rebuild();
		save();
		lastSync = 0;
	}

	/** The signature also covers the group, so a packet cannot be moved to another one. */
	private static byte[] signed(byte[] json) {
		return Vault.join(Vault.sha(Vault.unb64(state.key), AAD), json);
	}

	static boolean publish(BufferedImage image, String caption) {
		try {
			BufferedImage small = Pictures.fit(image, 480, 640);
			byte[] jpeg = Pictures.toJpeg(small, 0.85F);
			if (jpeg.length > 380_000) jpeg = Pictures.toJpeg(small, 0.4F);
			byte[] nonce = Vault.random(12), sealed = Vault.join(nonce, Vault.seal(Vault.unb64(state.key), nonce, AAD, jpeg));
			if (sealed.length > 400_000) return false;
			Event e = event("post", null, caption);
			e.photo = HexFormat.of().formatHex(Vault.sha(sealed));
			Store.putPhoto(file(e.photo), small, jpeg);
			Out o = new Out();
			o.photo = e.photo;
			o.packet = Vault.b64(sealed);
			state.out.add(o);
			put(e);
			return true;
		} catch (IOException | GeneralSecurityException e) {
			ResurgencePhone.LOG.warn("Cannot publish", e);
			return false;
		}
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
		Out o = new Out();
		o.photo = p.event.photo;
		o.delete = true;
		put(event("delete", p.event.id, null));
		state.out.add(o);
		Store.deletePhoto(file(p.event.photo));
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
		State s = state;
		NET.execute(() -> {
			boolean ok = false;
			try {
				HttpResponse<byte[]> r = call(s, "GET", "/v1/photo/" + id, new byte[0], null);
				byte[] d = r.body();
				if (r.statusCode() == 200 && d.length > 28 && HexFormat.of().formatHex(Vault.sha(d)).equals(id)) {
					byte[] jpeg = Vault.open(Vault.unb64(s.key), Arrays.copyOf(d, 12), AAD, d, 12, d.length - 12);
					BufferedImage img = Pictures.fromJpeg(jpeg, 1024);
					Minecraft.getInstance().execute(() -> {
						Store.putPhoto(name, img, jpeg);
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

	private static final Map<String, Long> LATER = new LinkedHashMap<>();

	private static void retry(String id) {
		LATER.put(id, System.currentTimeMillis() + 15_000);
	}

	// ---- network ----

	private static HttpResponse<byte[]> call(State s, String method, String path, byte[] body, String owner) throws IOException, InterruptedException {
		if (http == null) http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
		String time = "" + System.currentTimeMillis();
		String text = method + "\n" + path + "\n" + time + "\n" + (owner == null ? "" : owner) + "\n" + HexFormat.of().formatHex(Vault.sha(body));
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(s.url + path)).timeout(Duration.ofSeconds(20))
				.header("X-Time", time)
				.header("X-Auth", HexFormat.of().formatHex(Vault.mac(s.token.getBytes(StandardCharsets.US_ASCII), text.getBytes(StandardCharsets.UTF_8))))
				.method(method, body.length == 0 ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
		if (s.cloud) b.header("X-Token", s.token);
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
		if (!joined() || syncing) return;
		long now = System.currentTimeMillis();
		LATER.entrySet().removeIf(e -> e.getValue() < now && loading.remove(e.getKey()));
		boolean watching = PhoneView.open() && PhoneUi.insta();
		if (now - lastSync < (watching ? 8_000 : 90_000)) return;
		lastSync = now;
		syncing = true;
		State s = state;
		List<Out> out = List.copyOf(s.out);
		int after = s.next;
		NET.execute(() -> sync(s, out, after));
	}

	private static void sync(State s, List<Out> out, int after) {
		List<Out> gone = new ArrayList<>();
		List<Event> fresh = new ArrayList<>();
		int next = after, bad = 0;
		boolean ok = false, more = false;
		try {
			for (Out o : out) {
				int code = o.delete ? call(s, "DELETE", "/v1/photo/" + o.photo, new byte[0], owner(o.photo)).statusCode()
						: o.photo != null ? call(s, "POST", "/v1/photo/" + o.photo, Vault.unb64(o.packet), hash(owner(o.photo))).statusCode()
						: call(s, "POST", "/v1/events", Vault.unb64(o.packet), null).statusCode();
				// a full bridge (507) or a refused access (403, 429) can change: keep it and try again
				if (code != 200) throw new IOException("Bridge answered " + code);
				gone.add(o);
			}
			HttpResponse<byte[]> r = call(s, "GET", "/v1/events?after=" + after, new byte[0], null);
			if (r.statusCode() != 200) throw new IOException("Bridge answered " + r.statusCode());
			ByteBuffer b = ByteBuffer.wrap(r.body());
			int total = b.getInt();
			if (total < after) next = 0; // the bridge was emptied: read it again from the start
			else while (b.remaining() >= 4) {
				byte[] packet = new byte[Math.clamp(b.getInt(), 0, b.remaining())];
				b.get(packet);
				next++;
				Event e = open(s, packet);
				if (e == null) bad++;
				else fresh.add(e);
			}
			more = next < total;
			ok = true;
		} catch (IOException | RuntimeException e) {
			ResurgencePhone.LOG.debug("Bridge not reachable", e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		int cursor = next, unreadable = bad;
		boolean good = ok, again = more;
		Minecraft.getInstance().execute(() -> {
			syncing = false;
			if (state != s) return;
			tried = true;
			if (reachable != good) PhoneUi.dirty();
			reachable = good;
			s.out.removeAll(gone);
			boolean first = s.next == 0;
			s.next = cursor;
			s.unreadable += unreadable;
			if (again) lastSync = 0;
			for (Event e : fresh) take(s, e, first);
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
		if (first || e.author.equals(me())) return;
		Post p = e.target == null ? null : posts.get(e.target);
		if (p != null && p.event.author.equals(me()) && (e.kind.equals("comment") || e.kind.equals("like") && e.on)) {
			PhoneUi.instaNotice(e.name, e.kind.equals("like") ? PhoneUi.tr("insta.liked") : e.text);
		}
	}

	private static Event open(State s, byte[] d) {
		try {
			byte[] in = Vault.open(Vault.unb64(s.key), Arrays.copyOf(d, 12), AAD, d, 12, d.length - 12);
			byte[] author = Arrays.copyOf(in, 32), json = Arrays.copyOfRange(in, 96, in.length);
			if (!Vault.verify(author, Vault.join(Vault.sha(Vault.unb64(s.key), AAD), json), Arrays.copyOfRange(in, 32, 96))) return null;
			Event e = GSON.fromJson(new String(json, StandardCharsets.UTF_8), Event.class);
			if (e.kind == null || e.id == null || e.id.length() > 40) return null;
			if (e.kind.equals("post") && (e.photo == null || !e.photo.matches("[0-9a-f]{64}"))) return null;
			e.author = Vault.b64(author);
			e.name = Friends.name(e.name);
			e.text = Friends.clean(e.text, MAX_CAPTION);
			e.time = Math.min(e.time, System.currentTimeMillis());
			e.waiting = false;
			return e;
		} catch (GeneralSecurityException | RuntimeException e) {
			return null;
		}
	}
}
