package dev.resurgence.phone.client;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.resurgence.phone.ResurgencePhone;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;

/**
 * The music of CrafTunes: songs of the open catalogue of Audius, whole and without advertisements, and the files in the
 * music folder of this computer. A browser without a window plays them, with a folder of its own, so they go on behind
 * the other apps, with the phone in the pocket and while the game loads.
 */
final class Tunes {
	private Tunes() {}

	static final class Song {
		/** "a:" and the id in the catalogue, or "f:" and the path of a file. */
		String id = "", title = "", artist = "", by = "", art = "", genre = "";
		int seconds;

		@Override
		public boolean equals(Object o) {
			return o instanceof Song s && s.id.equals(id);
		}

		@Override
		public int hashCode() {
			return id.hashCode();
		}
	}

	static final class Mix {
		String name = "";
		List<Song> songs = new ArrayList<>();
	}

	/** Something of the catalogue that has songs in it. */
	record Shelf(String path, String name, String about, String art) {}

	static final int OFF = 0, ALL = 1, ONE = 2;
	static final int[] FADES = {0, 3, 6, 12}, SPEEDS = {50, 75, 100, 125, 150, 200};
	static final String[] TONES = {"flat", "bass", "voice", "treble", "night"};
	/** Decibel for 60, 230, 910, 3600 and 14000 Hz. */
	private static final int[][] BANDS = {{0, 0, 0, 0, 0}, {7, 4, 0, 0, 1}, {-3, 0, 4, 4, 0}, {-1, 0, 1, 4, 6}, {-5, -2, 1, 1, -3}};

	static final class State {
		List<Song> liked = new ArrayList<>(), recent = new ArrayList<>();
		List<Mix> mixes = new ArrayList<>();
		boolean shuffle, similar = true, even = true;
		int repeat, fade, speed = 100, tone;
	}

	static State state = new State();
	static final List<Song> queue = new ArrayList<>();
	/** The queue as it was before it was shuffled. */
	private static List<Song> order = new ArrayList<>();
	static int at = -1;
	static boolean playing, waiting;
	static double pos, length;
	/** When the music stops by itself, 0 for never; -1 at the end of the song. */
	static long sleep;

	private static final Gson GSON = new Gson();
	private static final long REST = 300_000;
	private static Tube.Browser browser;
	private static boolean starting;
	/** Each song that begins has a number: with it the page and the phone know that they speak of the same one. */
	private static int turn, broken;
	private static Song ready;
	private static long looked, used, began, restarted;
	private static volatile long answered;
	private static boolean video;

	/** Two players, so that a song can fade into the next, and five bands of tone. Without the game it falls silent. */
	private static final String PAGE = """
			<!doctype html><meta charset=utf-8><script>
			const X=new AudioContext(),out=X.createGain(),even=X.createDynamicsCompressor(),F=[60,230,910,3600,14000].map((f,i)=>{const b=X.createBiquadFilter();b.type=i==0?'lowshelf':i==4?'highshelf':'peaking';b.frequency.value=f;b.Q.value=0.9;return b});
			F.reduce((a,b)=>(a.connect(b),b));even.threshold.value=-20;even.ratio.value=4;even.knee.value=20;out.connect(X.destination);
			const A=[0,1].map(()=>{const a=new Audio(),g=X.createGain();a.crossOrigin='anonymous';a.preload='auto';X.createMediaElementSource(a).connect(g);g.connect(F[0]);return{a,g,url:''}});
			let c=0,turn=0,next=null,want=false,ended=false,fade=0,rate=1,seen=Date.now(),held=false,level=null;
			const load=(p,u,at)=>{p.url=u;p.a.src=u;p.a.currentTime=at||0};
			const go=(t,u,at,f)=>{const o=A[c],n=A[c^=1],T=X.currentTime;turn=t;ended=false;next=null;if(n.url!==u||n.a.error||at)load(n,u,at);n.a.playbackRate=n.a.defaultPlaybackRate=rate;
			for(const p of A)p.g.gain.cancelScheduledValues(T);n.g.gain.setValueAtTime(f?0:1,T);if(f)n.g.gain.linearRampToValueAtTime(1,T+f);o.g.gain.setValueAtTime(o.g.gain.value,T);o.g.gain.linearRampToValueAtTime(0,T+(f||0.05));
			setTimeout(()=>{if(A[c]!==o){o.a.pause()}},(f||0.06)*1000);X.resume();if(want)n.a.play().catch(()=>{})};
			window.P={play(t,u,at){want=true;go(t,u,at,0)},next(t,u){next=u?{t,u}:null},pause(){want=false;A.forEach(p=>p.a.pause())},resume(){want=true;X.resume();A[c].a.play().catch(()=>{})},seek(s){ended=false;A[c].a.currentTime=s;if(want)A[c].a.play().catch(()=>{})},
			set(v,r,f,b,e){out.gain.setTargetAtTime(v,X.currentTime,0.05);if(r!==rate){rate=r;A.forEach(p=>p.a.playbackRate=p.a.defaultPlaybackRate=r)}fade=f;b.forEach((d,i)=>F[i].gain.value=d);if(e!==level){level=e;F[4].disconnect();even.disconnect();if(e){F[4].connect(even);even.connect(out)}else F[4].connect(out)}},
			look(){seen=Date.now();if(held){held=false;if(want)A[c].a.play().catch(()=>{})}const a=A[c].a;return JSON.stringify({turn,at:a.currentTime||0,len:isFinite(a.duration)?a.duration:0,ended,wait:want&&!ended&&a.readyState<3,err:!!a.error})}};
			setInterval(()=>{const p=A[c],a=p.a,left=(a.duration-a.currentTime)/rate;
			if(Date.now()-seen>90000&&!held){held=true;A.forEach(p=>p.a.pause())}
			if(!want||held)return;if(a.ended&&!next){ended=true;return}if(!next||!a.duration||!isFinite(a.duration))return;
			const o=A[c^1];if(left<30+fade&&o.a.paused&&o.url!==next.u)load(o,next.u,0);
			// it fades only into a song that is there already
			if(a.ended||fade&&left<=fade&&a.duration>fade*3&&o.url===next.u&&o.a.readyState>2)go(next.t,next.u,0,a.ended?0:Math.min(fade,left))},50);
			</script>""";

	private static final class Look {
		int turn;
		double at, len;
		boolean ended, wait, err;
	}

	// ---- what is kept ----

	private static Path file() {
		return Store.root().resolve("craftunes.json");
	}

	static void load() {
		State s = Store.read(file(), State.class, new State());
		if (s.liked == null) s.liked = new ArrayList<>();
		if (s.recent == null) s.recent = new ArrayList<>();
		if (s.mixes == null) s.mixes = new ArrayList<>();
		s.mixes.removeIf(m -> m == null || m.name == null || m.songs == null);
		s.liked.removeIf(Tunes::strange);
		s.recent.removeIf(Tunes::strange);
		s.mixes.forEach(m -> m.songs.removeIf(Tunes::strange));
		s.tone = Math.clamp(s.tone, 0, TONES.length - 1);
		s.speed = Math.clamp(s.speed, 50, 200);
		s.fade = Math.clamp(s.fade, 0, 12);
		state = s;
	}

	private static boolean strange(Song s) {
		return s == null || s.id == null || s.title == null || s.artist == null || s.by == null || s.art == null || s.genre == null;
	}

	static void save() {
		Store.write(file(), state);
		PhoneUi.dirty();
	}

	/** Something about the sound or the order was changed. */
	static void changed() {
		save();
		prepare();
		sound();
	}

	static boolean liked(Song s) {
		return state.liked.contains(s);
	}

	static void like(Song s) {
		if (!state.liked.remove(s)) state.liked.addFirst(s);
		save();
	}

	// ---- playing ----

	static Song now() {
		return at >= 0 && at < queue.size() ? queue.get(at) : null;
	}

	static void play(List<Song> songs, int i) {
		if (i < 0 || i >= songs.size()) return;
		Song first = songs.get(i);
		order = new ArrayList<>(songs);
		queue.clear();
		queue.addAll(songs);
		at = i;
		if (state.shuffle) mix(first);
		broken = 0;
		begin(0);
	}

	private static void mix(Song first) {
		queue.remove(at);
		Collections.shuffle(queue);
		queue.addFirst(first);
		at = 0;
	}

	static void shuffle() {
		state.shuffle = !state.shuffle;
		Song s = now();
		if (s != null) {
			if (state.shuffle) mix(s);
			else {
				queue.clear();
				queue.addAll(order);
				at = Math.max(0, queue.indexOf(s));
			}
		}
		changed();
	}

	/** After the song of now, or at the end. */
	static void add(Song s, boolean soon) {
		if (now() == null) {
			play(List.of(s), 0);
			return;
		}
		queue.add(soon ? at + 1 : queue.size(), s);
		order.add(s);
		prepare();
		PhoneUi.toast(PhoneUi.tr("tunes.queued"));
	}

	/** Takes one of those that come later out of the queue. */
	static void drop(int i) {
		if (i <= at || i >= queue.size()) return;
		order.remove(queue.remove(i));
		prepare();
	}

	static void jump(int i) {
		at = i;
		begin(0);
	}

	private static void begin(double from) {
		Song s = now();
		if (s == null) return;
		playing = waiting = true;
		pos = from;
		length = s.seconds;
		turn++;
		Tube.pause();
		recent(s);
		if (browser == null) start();
		else {
			tell("P.play(" + turn + "," + GSON.toJson(url(s)) + "," + from + ")");
			sound();
			prepare();
		}
		PhoneUi.dirty();
	}

	private static void recent(Song s) {
		state.recent.remove(s);
		state.recent.addFirst(s);
		while (state.recent.size() > 50) state.recent.removeLast();
		save();
	}

	private static String url(Song s) {
		return s.id.startsWith("f:") ? Path.of(s.id.substring(2)).toUri().toString() : API + "tracks/" + s.id.substring(2) + "/stream";
	}

	/** The place in the queue of the song after this one, or -1. */
	private static int after() {
		if (now() == null) return -1;
		if (state.repeat == ONE) return at;
		if (at + 1 < queue.size()) return at + 1;
		return state.repeat == ALL ? 0 : -1;
	}

	/** Tells the page what comes next, so that there is no hole between two songs. */
	private static void prepare() {
		if (browser == null || now() == null) return;
		int i = after();
		if (i < 0 && state.similar && !searching) similar();
		ready = i < 0 || sleep == -1 ? null : queue.get(i);
		tell("P.next(" + (turn + 1) + "," + (ready == null ? "null" : GSON.toJson(url(ready))) + ")");
	}

	private static boolean searching;

	/** The queue ends: more of the same kind follows, as long as the player likes it so. */
	private static void similar() {
		Song s = now();
		if (s.genre.isEmpty()) return;
		searching = true;
		songs("tracks/trending?time=month&limit=60&genre=" + code(s.genre), found -> {
			searching = false;
			List<Song> more = new ArrayList<>(found == null ? List.of() : found);
			more.removeAll(queue);
			Collections.shuffle(more);
			if (more.isEmpty() || now() == null || after() >= 0) return;
			more = more.subList(0, Math.min(10, more.size()));
			queue.addAll(more);
			order.addAll(more);
			prepare();
		});
	}

	static void next() {
		int i = state.repeat == ONE && at + 1 < queue.size() ? at + 1 : after();
		if (i < 0) return;
		at = i;
		begin(0);
	}

	static void previous() {
		if (now() == null) return;
		if (pos < 4 && at > 0) at--;
		begin(0);
	}

	static void toggle() {
		if (now() == null) return;
		if (playing) pause();
		else if (browser == null) begin(pos);
		else {
			playing = true;
			Tube.pause();
			tell("P.resume()");
		}
		PhoneUi.dirty();
	}

	static void pause() {
		if (!playing) return;
		playing = waiting = false;
		tell("P.pause()");
		PhoneUi.dirty();
	}

	static void seek(double part) {
		if (length <= 0) return;
		pos = Math.clamp(part, 0, 1) * Math.max(0, length - 0.5);
		tell("P.seek(" + pos + ")");
	}

	private static void tell(String code) {
		if (browser != null) browser.js(code);
	}

	private static void sound() {
		float loud = Minecraft.getInstance().options.getSoundSourceVolume(SoundSource.MASTER) * Store.settings.media / 100F;
		if (CallClient.active()) loud *= 0.25F; // the friends are heard above it
		tell(String.format(Locale.ROOT, "P.set(%.3f,%.2f,%d,%s,%b)", Math.clamp(loud, 0, 1), state.speed / 100F, state.fade, java.util.Arrays.toString(BANDS[state.tone]), state.even));
	}

	private static void start() {
		if (starting || !Minecraft.getInstance().isRunning()) return;
		List<Path> found = Tube.places();
		if (found.isEmpty()) {
			playing = waiting = false;
			PhoneUi.toast(PhoneUi.tr("tunes.none"));
			return;
		}
		starting = true;
		Path home = Store.root();
		Thread t = new Thread(() -> {
			Tube.Browser[] self = {null};
			Tube.Browser b = self[0] = new Tube.Browser(() -> Minecraft.getInstance().execute(() -> gone(self[0])));
			boolean ok = false;
			try {
				Path page = home.resolve("craftunes.html");
				Files.writeString(page, PAGE);
				// only this page is ever opened here, and it has to play the files of the player too
				Tube.launch(b, found.getFirst(), home, "music", "--allow-file-access-from-files", "--disable-background-timer-throttling", "--disable-renderer-backgrounding", "--disable-gpu");
				b.call("Page.enable", Map.of());
				b.call("Browser.setDownloadBehavior", Map.of("behavior", "deny"));
				b.call("Page.navigate", Map.of("url", page.toUri().toString())).get(10, java.util.concurrent.TimeUnit.SECONDS);
				for (int i = 0; i < 100 && !ok; i++) {
					JsonObject r = b.js("!!window.P").get(5, java.util.concurrent.TimeUnit.SECONDS).getAsJsonObject("result");
					ok = r != null && r.has("value") && r.get("value").getAsBoolean();
					if (!ok) Thread.sleep(30);
				}
				if (!ok) throw new IOException("The page of the music does not open");
			} catch (Exception e) {
				ResurgencePhone.LOG.warn("Cannot play music", e);
				if (b.process != null) b.end();
				else if (b.lock != null) b.unlock();
				ok = false;
			}
			boolean good = ok;
			Minecraft.getInstance().execute(() -> {
				starting = false;
				if (!good) {
					playing = waiting = false;
					PhoneUi.toast(PhoneUi.tr("tunes.failed"));
					return;
				}
				browser = b;
				began = answered = used = System.currentTimeMillis();
				if (playing) begin(pos);
			});
		}, "Resurgence Phone music");
		t.setDaemon(true);
		t.start();
	}

	private static void gone(Tube.Browser b) {
		if (b != browser) return;
		boolean soon = System.currentTimeMillis() - began < 10_000;
		browser = null;
		b.end();
		if (playing && !soon) begin(pos);
		else playing = waiting = false;
	}

	/** Every tick of the game, also in its menus. */
	static void tick() {
		if (browser == null) return;
		long now = System.currentTimeMillis();
		if (Tube.playing() && !video) pause();
		video = Tube.playing();
		if (sleep > 0 && now > sleep) {
			sleep = 0;
			pause();
		}
		if (playing) used = now;
		else if (now - used > REST) {
			close();
			return;
		}
		if (now - looked < 400) return;
		if (now - looked > 5000) answered = now; // the game stood still, not the page
		looked = now;
		if (now - answered > 12_000 && now - restarted > 15_000) {
			restarted = now;
			Tube.Browser b = browser;
			browser = null;
			b.kill();
			if (playing) begin(pos);
			return;
		}
		sound();
		Tube.Browser b = browser;
		b.js("P.look()").thenAccept(r -> {
			JsonObject v = r.getAsJsonObject("result");
			if (v == null || !v.has("value")) return;
			Look l = GSON.fromJson(v.get("value").getAsString(), Look.class);
			answered = System.currentTimeMillis();
			Minecraft.getInstance().execute(() -> {
				if (b == browser) heard(l);
			});
		});
	}

	private static void heard(Look l) {
		Song s = now();
		if (s == null) return;
		if (l.turn == turn + 1 && ready != null) { // the page went on by itself
			int i = after();
			at = i >= 0 && queue.get(i).equals(ready) ? i : Math.max(0, queue.indexOf(ready));
			turn = l.turn;
			s = now();
			recent(s);
			prepare();
		}
		if (l.turn != turn) return;
		int before = (int) pos;
		pos = l.at;
		length = l.len > 0 ? l.len : s.seconds;
		if (waiting != l.wait || before != (int) pos) PhoneUi.dirtySlow();
		waiting = l.wait;
		if (l.at > 3) broken = 0;
		if (l.err && playing) {
			PhoneUi.toast(PhoneUi.tr("tunes.broken"));
			int i = at + 1 < queue.size() ? at + 1 : -1;
			if (++broken > 3 || i < 0) pause();
			else {
				at = i;
				begin(0);
			}
		} else if (l.ended && playing) {
			if (sleep == -1) sleep = 0;
			else if (after() >= 0) {
				at = after();
				begin(0);
				return;
			}
			pause();
			pos = 0;
		}
	}

	static void close() {
		Tube.Browser b = browser;
		browser = null;
		playing = waiting = false;
		if (b != null) b.end();
	}

	static void stop() {
		Tube.Browser b = browser;
		close();
		if (b != null) b.finish();
	}

	// ---- the catalogue ----

	private static final String API = "https://api.audius.co/v1/";
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NORMAL).build();
	private static final ExecutorService NET = Executors.newFixedThreadPool(4, r -> {
		Thread t = new Thread(r, "Resurgence Phone music catalogue");
		t.setDaemon(true);
		return t;
	});

	static String code(String s) {
		return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
	}

	/** Songs of a list of the catalogue; null when it does not answer. The answer comes back on the thread of the game. */
	static void songs(String path, Consumer<List<Song>> then) {
		ask(path, data -> {
			List<Song> out = new ArrayList<>();
			for (JsonElement e : data) {
				JsonObject o = e.getAsJsonObject();
				if (no(o, "is_available") || no(o, "is_streamable") || o.has("is_stream_gated") && o.get("is_stream_gated").getAsBoolean()) continue;
				Song s = new Song();
				s.id = "a:" + word(o, "id").replaceAll("[^A-Za-z0-9]", "");
				s.title = Friends.clean(word(o, "title"), 120);
				s.genre = word(o, "genre");
				s.seconds = o.has("duration") ? o.get("duration").getAsInt() : 0;
				s.art = art(o, "artwork");
				if (o.get("user") instanceof JsonObject u) {
					s.artist = Friends.clean(word(u, "name"), 60);
					s.by = word(u, "id").replaceAll("[^A-Za-z0-9]", "");
				}
				if (s.id.length() > 2 && !s.title.isBlank()) out.add(s);
			}
			return out;
		}, then);
	}

	static void shelves(String path, boolean people, Consumer<List<Shelf>> then) {
		ask(path, data -> {
			List<Shelf> out = new ArrayList<>();
			for (JsonElement e : data) {
				JsonObject o = e.getAsJsonObject();
				String id = word(o, "id").replaceAll("[^A-Za-z0-9]", ""), name = Friends.clean(word(o, people ? "name" : "playlist_name"), 80);
				int many = o.has("track_count") && !o.get("track_count").isJsonNull() ? o.get("track_count").getAsInt() : 0;
				if (id.isEmpty() || name.isBlank() || many == 0) continue;
				String who = o.get("user") instanceof JsonObject u ? Friends.clean(word(u, "name"), 60) : "";
				out.add(new Shelf(people ? "users/" + id + "/tracks?sort=plays&limit=50" : "playlists/" + id + "/tracks", name, people ? "" : who, art(o, people ? "profile_picture" : "artwork")));
			}
			return out;
		}, then);
	}

	private static <T> void ask(String path, java.util.function.Function<JsonArray, T> read, Consumer<T> then) {
		NET.execute(() -> {
			T found = null;
			try {
				HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(API + path)).timeout(Duration.ofSeconds(15)).build(), HttpResponse.BodyHandlers.ofString());
				if (r.statusCode() == 200 && JsonParser.parseString(r.body()).getAsJsonObject().get("data") instanceof JsonArray a) found = read.apply(a);
			} catch (IOException | RuntimeException e) {
				ResurgencePhone.LOG.debug("The catalogue of the music does not answer", e);
			} catch (InterruptedException e) {
				return;
			}
			T got = found;
			Minecraft.getInstance().execute(() -> {
				then.accept(got);
				PhoneUi.dirty();
			});
		});
	}

	private static boolean no(JsonObject o, String key) {
		return o.has(key) && !o.get(key).isJsonNull() && !o.get(key).getAsBoolean();
	}

	private static String word(JsonObject o, String key) {
		return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : "";
	}

	private static String art(JsonObject o, String key) {
		return o.get(key) instanceof JsonObject a ? word(a, "480x480") : "";
	}

	private static final Map<String, BufferedImage> ART = new LinkedHashMap<>(64, 0.75F, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, BufferedImage> eldest) {
			return size() > 150;
		}
	};
	private static final Set<String> COMING = new HashSet<>();

	/** The cover, or null while it is on its way or when there is none. */
	static BufferedImage cover(String url) {
		if (!url.startsWith("https://")) return null;
		BufferedImage img = ART.get(url);
		if (img != null || !COMING.add(url)) return img; // one that failed is not asked again
		NET.execute(() -> {
			try {
				HttpResponse<InputStream> r = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).build(), HttpResponse.BodyHandlers.ofInputStream());
				byte[] data;
				try (InputStream in = r.body()) {
					data = in.readNBytes(2_000_000);
				}
				BufferedImage raw = r.statusCode() == 200 ? small(data) : null;
				if (raw == null) return;
				BufferedImage fit = Pictures.fit(raw, 320, 320);
				Minecraft.getInstance().execute(() -> {
					ART.put(url, fit);
					COMING.remove(url);
					PhoneUi.dirty();
				});
			} catch (IOException | RuntimeException e) {
				ResurgencePhone.LOG.debug("No cover", e);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		});
		return null;
	}

	/** Looks at the size first: the picture comes from somebody else. */
	private static BufferedImage small(byte[] data) throws IOException {
		try (var in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
			var readers = ImageIO.getImageReaders(in);
			if (!readers.hasNext()) return null;
			var reader = readers.next();
			try {
				reader.setInput(in, true, true);
				return reader.getWidth(0) > 2048 || reader.getHeight(0) > 2048 ? null : reader.read(0);
			} finally {
				reader.dispose();
			}
		}
	}

	// ---- the music of this computer ----

	static List<Song> files = List.of();

	static Path folder() {
		return Path.of(System.getProperty("user.home"), "Music");
	}

	static void lookForFiles() {
		NET.execute(() -> {
			List<Song> out = new ArrayList<>();
			try (Stream<Path> all = Files.walk(folder(), 4)) {
				all.filter(p -> p.toString().toLowerCase(Locale.ROOT).matches(".*\\.(mp3|m4a|flac|ogg|opus|wav)")).limit(3000).sorted().forEach(p -> {
					String name = p.getFileName().toString().replaceAll("\\.[^.]*$", "");
					int cut = name.indexOf(" - ");
					Song s = new Song();
					s.id = "f:" + p.toAbsolutePath();
					s.title = cut > 0 ? name.substring(cut + 3) : name;
					s.artist = cut > 0 ? name.substring(0, cut) : "";
					out.add(s);
				});
			} catch (IOException | RuntimeException e) {
				ResurgencePhone.LOG.debug("No music folder", e);
			}
			Minecraft.getInstance().execute(() -> {
				files = out;
				PhoneUi.dirty();
			});
		});
	}
}
