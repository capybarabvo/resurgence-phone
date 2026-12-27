package dev.resurgence.phone.client;

import dev.resurgence.phone.ResurgencePhone;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageInputStream;
import net.minecraft.client.Minecraft;

/** Pictures that move, for the messages. They travel and are kept as a few small JPEGs with their times, light enough for one message. */
final class Gif {
	private Gif() {}

	private static final int MAGIC = 0x52504731, MAX = 360_000, FRAMES = 90, MAX_FRAMES = 200, MAX_FILE = 20_000_000;
	private static final int[] SIDES = {240, 180, 130};
	private static final Pattern NAME = Pattern.compile("gif_\\d+_(\\d+)x(\\d+)\\.gif");
	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Resurgence Phone gif");
		t.setDaemon(true);
		return t;
	});

	static boolean is(String name) {
		return name.endsWith(".gif");
	}

	/** What came with a message is one of these, and not a photo. */
	static boolean is(byte[] data) {
		return data.length > 4 && ByteBuffer.wrap(data).getInt() == MAGIC;
	}

	// ---- from a file of the computer ----

	/** Makes any GIF small enough for a message. */
	static byte[] pack(byte[] file) throws IOException {
		List<BufferedImage> pictures = new ArrayList<>();
		List<Integer> times = new ArrayList<>();
		ImageReader reader = ImageIO.getImageReadersByFormatName("gif").next();
		try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(file))) {
			reader.setInput(in);
			int count = Math.min(reader.getNumImages(true), 2000), step = (count + FRAMES - 1) / FRAMES;
			int[] size = size(reader);
			BufferedImage canvas = new BufferedImage(size[0], size[1], BufferedImage.TYPE_INT_ARGB), before = null;
			for (int i = 0; i < count; i++) {
				IIOMetadata about = reader.getImageMetadata(i);
				IIOMetadataNode root = (IIOMetadataNode) about.getAsTree(about.getNativeMetadataFormatName());
				IIOMetadataNode place = part(root, "ImageDescriptor"), way = part(root, "GraphicControlExtension");
				int x = number(place, "imageLeftPosition"), y = number(place, "imageTopPosition"), time = number(way, "delayTime") * 10;
				String after = way == null ? "" : way.getAttribute("disposalMethod");
				BufferedImage img = reader.read(i);
				if (after.equals("restoreToPrevious")) before = copy(canvas);
				Graphics2D g = canvas.createGraphics();
				g.drawImage(img, x, y, null);
				// like the browsers: a time that is too short means that nobody chose one
				if (time < 20) time = 100;
				if (i % step == 0) {
					pictures.add(flat(canvas));
					times.add(time);
				} else times.set(times.size() - 1, times.getLast() + time);
				if (after.equals("restoreToBackgroundColor")) {
					g.setComposite(AlphaComposite.Clear);
					g.fillRect(x, y, img.getWidth(), img.getHeight());
				}
				g.dispose();
				if (after.equals("restoreToPrevious")) canvas = before;
			}
		} catch (RuntimeException e) {
			throw new IOException("Broken GIF", e);
		} finally {
			reader.dispose();
		}
		if (pictures.isEmpty()) throw new IOException("Empty GIF");
		for (int side : SIDES) for (float quality = 0.7F; quality > 0.2F; quality -= 0.16F) {
			ByteArrayOutputStream all = new ByteArrayOutputStream();
			DataOutputStream out = new DataOutputStream(all);
			out.writeInt(MAGIC);
			out.writeShort(pictures.size());
			for (int i = 0; i < pictures.size() && all.size() <= MAX; i++) {
				byte[] jpeg = Pictures.toJpeg(Pictures.fit(pictures.get(i), side, side), quality);
				out.writeShort(Math.min(times.get(i), 30_000));
				out.writeInt(jpeg.length);
				out.write(jpeg);
			}
			if (all.size() <= MAX) return all.toByteArray();
		}
		throw new IOException("The GIF is too heavy");
	}

	private static int[] size(ImageReader reader) throws IOException {
		IIOMetadata about = reader.getStreamMetadata();
		IIOMetadataNode screen = about == null ? null : part((IIOMetadataNode) about.getAsTree(about.getNativeMetadataFormatName()), "LogicalScreenDescriptor");
		int w = Math.max(number(screen, "logicalScreenWidth"), reader.getWidth(0)), h = Math.max(number(screen, "logicalScreenHeight"), reader.getHeight(0));
		if (w > 4096 || h > 4096 || (long) w * h > 5_000_000) throw new IOException("GIF too large: " + w + "x" + h);
		return new int[] {w, h};
	}

	private static IIOMetadataNode part(IIOMetadataNode root, String name) {
		return (IIOMetadataNode) root.getElementsByTagName(name).item(0);
	}

	private static int number(IIOMetadataNode node, String name) {
		return node == null || node.getAttribute(name).isEmpty() ? 0 : Integer.parseInt(node.getAttribute(name));
	}

	private static BufferedImage copy(BufferedImage from) {
		BufferedImage out = new BufferedImage(from.getWidth(), from.getHeight(), BufferedImage.TYPE_INT_ARGB);
		out.setData(from.getRaster());
		return out;
	}

	/** Small, and with something behind what can be seen through. */
	private static BufferedImage flat(BufferedImage from) {
		BufferedImage out = new BufferedImage(from.getWidth(), from.getHeight(), BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		g.drawImage(from, 0, 0, new Color(0x2A2C33), null);
		g.dispose();
		return Pictures.fit(out, SIDES[0], SIDES[0]);
	}

	// ---- kept on this computer ----

	private record Reel(int[] times, byte[][] pictures) {}

	/** The data comes from another player. */
	private static Reel open(byte[] data) throws IOException {
		try {
			ByteBuffer in = ByteBuffer.wrap(data);
			if (in.getInt() != MAGIC) throw new IOException("Not a GIF of the phone");
			int n = in.getShort();
			if (n < 1 || n > MAX_FRAMES) throw new IOException("GIF too long");
			Reel r = new Reel(new int[n], new byte[n][]);
			for (int i = 0; i < n; i++) {
				r.times[i] = Math.clamp(in.getShort(), 20, 30_000);
				int size = in.getInt();
				if (size < 1 || size > in.remaining()) throw new IOException("Broken GIF");
				in.get(r.pictures[i] = new byte[size]);
			}
			return r;
		} catch (java.nio.BufferUnderflowException e) {
			throw new IOException("Broken GIF", e);
		}
	}

	static BufferedImage cover(byte[] data) throws IOException {
		return Pictures.fromJpeg(open(data).pictures[0], 512);
	}

	private static List<String> all;

	/** All that were sent and received, the newest first. */
	static List<String> all() {
		if (all == null) {
			all = new ArrayList<>();
			if (Files.isDirectory(Store.photoDir())) try (var files = Files.list(Store.photoDir())) {
				files.map(p -> p.getFileName().toString()).filter(n -> NAME.matcher(n).matches()).sorted(Comparator.reverseOrder()).forEach(all::add);
			} catch (IOException e) {
				ResurgencePhone.LOG.warn("Cannot list the GIFs", e);
			}
		}
		return all;
	}

	private static long lastName;

	/** Keeps it and returns its name, that says how large it is. */
	static String save(byte[] data) throws IOException {
		BufferedImage first = cover(data);
		lastName = Math.max(lastName + 1, System.currentTimeMillis());
		String name = "gif_" + lastName + "_" + first.getWidth() + "x" + first.getHeight() + ".gif";
		all().addFirst(name);
		WORKER.execute(() -> {
			try {
				Files.createDirectories(Store.photoDir());
				Files.write(Store.photoDir().resolve(name), data);
			} catch (IOException e) {
				ResurgencePhone.LOG.warn("Cannot save the GIF", e);
			}
		});
		return name;
	}

	static void bytes(String name, Consumer<byte[]> then, Runnable missing) {
		WORKER.execute(() -> {
			try {
				byte[] data = Files.readAllBytes(Store.photoDir().resolve(name));
				Minecraft.getInstance().execute(() -> then.accept(data));
			} catch (IOException e) {
				Minecraft.getInstance().execute(missing);
			}
		});
	}

	// ---- choosing one ----

	/** One is being prepared. */
	static volatile boolean busy;

	/** The window of the system to choose a file. */
	static void choose() {
		get(() -> {
			String path;
			try (var stack = org.lwjgl.system.MemoryStack.stackPush()) {
				var only = stack.mallocPointer(1).put(stack.UTF8("*.gif")).flip();
				path = org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_openFileDialog("GIF", "", only, "GIF", false);
			}
			return path == null ? null : read(Path.of(path));
		});
	}

	static void bring(Path file) {
		get(() -> read(file));
	}

	private static byte[] read(Path file) throws IOException {
		if (Files.size(file) > MAX_FILE) throw new IOException("The GIF is too heavy");
		return Files.readAllBytes(file);
	}

	/** From a link the player has copied: of the GIF, or of the page that shows it. */
	static void paste(String text) {
		String link = text == null ? "" : text.strip();
		if (!link.matches("https?://[^\\s\"<>]+")) {
			PhoneUi.toast(PhoneUi.tr("gif.link"));
			return;
		}
		get(() -> {
			byte[] data = fetch(link);
			if (gif(data)) return data;
			Matcher m = Pattern.compile("https://[^\\s\"'<>\\\\]+\\.gif").matcher(new String(data, StandardCharsets.UTF_8));
			if (!m.find()) throw new IOException("No GIF at the link");
			return fetch(m.group());
		});
	}

	private static byte[] fetch(String link) throws IOException, InterruptedException {
		try (HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(10)).build()) {
			HttpResponse<InputStream> r = http.send(HttpRequest.newBuilder(URI.create(link)).timeout(Duration.ofSeconds(20)).build(), HttpResponse.BodyHandlers.ofInputStream());
			try (InputStream in = r.body()) {
				byte[] data = in.readNBytes(MAX_FILE + 1);
				if (r.statusCode() != 200 || data.length > MAX_FILE) throw new IOException("Answer " + r.statusCode() + ", " + data.length + " bytes");
				return data;
			}
		}
	}

	private static boolean gif(byte[] data) {
		return data.length > 6 && data[0] == 'G' && data[1] == 'I' && data[2] == 'F' && data[3] == '8';
	}

	private static void get(java.util.concurrent.Callable<byte[]> from) {
		if (busy) return;
		busy = true;
		PhoneUi.dirty();
		Thread t = new Thread(() -> {
			String said = null;
			try {
				byte[] file = from.call();
				if (file != null) {
					byte[] ready = pack(file);
					Minecraft.getInstance().execute(() -> {
						try {
							save(ready);
						} catch (IOException e) {
							ResurgencePhone.LOG.warn("Cannot keep the GIF", e);
						}
					});
					said = "gif.ready";
				}
			} catch (Exception e) {
				ResurgencePhone.LOG.warn("Cannot use the GIF: {}", e.toString());
				said = "gif.bad";
			}
			String word = said;
			Minecraft.getInstance().execute(() -> {
				busy = false;
				if (word != null) PhoneUi.toast(PhoneUi.tr(word));
				PhoneUi.dirty();
			});
		}, "Resurgence Phone gif file");
		t.setDaemon(true);
		t.start();
	}

	// ---- on the screen ----

	/** Those that move now: one picture at a time is opened, so many of them weigh nothing. */
	private static final class Slot {
		final Moving picture;
		String name = "";
		Reel reel;
		int at;
		long next, used;
		boolean busy;

		Slot(int i) {
			picture = new Moving("gif_" + i);
		}
	}

	private static final Slot[] SLOTS = new Slot[12];
	private static final Map<String, Slot> SHOWN = new HashMap<>();
	/** For the tests. */
	static long moved;

	/** Width and height within this room. */
	static double[] size(String name, double w, double h) {
		Matcher m = NAME.matcher(name);
		if (!m.matches()) return new double[] {h, h};
		double iw = Integer.parseInt(m.group(1)), ih = Integer.parseInt(m.group(2)), s = Math.min(w / iw, h / ih);
		return new double[] {iw * s, ih * s};
	}

	static void draw(Ui ui, String name, double x, double y, double w, double h) {
		Slot s = SHOWN.get(name);
		if (s == null) {
			int free = 0;
			for (int i = 0; i < SLOTS.length; i++) {
				if (SLOTS[i] == null) SLOTS[i] = new Slot(i);
				if (SLOTS[i].used < SLOTS[free].used) free = i;
			}
			s = SLOTS[free];
			SHOWN.remove(s.name);
			SHOWN.put(name, s);
			s.name = name;
			s.reel = null;
			s.at = 0;
			s.next = 0;
			s.picture.hide();
			Slot mine = s;
			bytes(name, data -> {
				try {
					if (mine.name.equals(name)) mine.reel = open(data);
				} catch (IOException e) {
					ResurgencePhone.LOG.debug("Bad GIF {}", name);
				}
			}, () -> { });
		}
		s.used = System.currentTimeMillis();
		if (s.picture.w > 0) ui.quad(s.picture.id, x, y, w, h, 0, 0, 1, 1);
		else ui.icon("album", x + w / 2, y + h / 2, 4, 0xFF8A8C95);
	}

	/** Every frame of the game: the next picture of those that were on the screen a moment ago. */
	static void tick() {
		if (SHOWN.isEmpty()) return;
		long now = System.currentTimeMillis();
		for (Slot s : SHOWN.values()) {
			if (s.reel == null || s.busy || now < s.next || now - s.used > 1500 || s.reel.pictures.length == 1 && s.picture.w > 0) continue;
			Reel reel = s.reel;
			int at = s.at % reel.pictures.length;
			s.busy = true;
			WORKER.execute(() -> {
				BufferedImage img = null;
				try {
					img = Pictures.fromJpeg(reel.pictures[at], 512);
				} catch (IOException e) {
					ResurgencePhone.LOG.debug("Bad picture in a GIF", e);
				}
				BufferedImage ready = img;
				Minecraft.getInstance().execute(() -> {
					s.busy = false;
					if (s.reel != reel) return;
					s.at = at + 1;
					s.next = Math.max(s.next + reel.times[at], System.currentTimeMillis() - 100);
					if (ready == null) return;
					s.picture.show(ready);
					moved++;
				});
			});
		}
	}
}
