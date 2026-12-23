package dev.resurgence.phone.ponte;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The bridge of Instacraft. It keeps sealed packets and hands them out to who knows the access code.
 * It cannot read posts, comments or photos: their key is created in the phones and never sent here.
 */
public final class Ponte {
	private static final int MAX_EVENT = 6_000, MAX_EVENTS = 50_000, MAX_PHOTO = 400_000, PAGE = 1_000_000;
	private static final long MAX_DISK = 2L << 30, CLOCK = 10 * 60_000;

	private final Path dir;
	private final byte[] token;
	private final List<byte[]> events = new ArrayList<>();
	private final Set<String> known = new HashSet<>();
	private final Map<String, int[]> refusals = new ConcurrentHashMap<>();
	private long disk;

	private Ponte(Path dir) throws IOException {
		this.dir = dir;
		Files.createDirectories(dir.resolve("foto"));
		Path file = dir.resolve("codice-accesso.txt");
		if (!Files.exists(file)) {
			byte[] fresh = new byte[24];
			new SecureRandom().nextBytes(fresh);
			Files.writeString(file, Base64.getUrlEncoder().withoutPadding().encodeToString(fresh));
		}
		token = Files.readString(file).strip().getBytes(StandardCharsets.US_ASCII);
		load();
		try (var files = Files.list(dir.resolve("foto"))) {
			for (Path p : files.toList()) disk += Files.size(p);
		}
	}

	private void load() throws IOException {
		Path log = dir.resolve("eventi.bin");
		if (!Files.exists(log)) return;
		long good = 0;
		try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(log)))) {
			while (true) {
				int n = in.readInt();
				if (n < 1 || n > MAX_EVENT) break;
				byte[] e = new byte[n];
				in.readFully(e);
				events.add(e);
				known.add(sha(e));
				good += 4 + n;
			}
		} catch (EOFException end) {
			// normal end, or a last packet cut by a power failure
		}
		if (good < Files.size(log)) {
			try (var ch = java.nio.channels.FileChannel.open(log, StandardOpenOption.WRITE)) {
				ch.truncate(good);
			}
		}
	}

	private static String sha(byte[] data) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	private void handle(HttpExchange x) throws IOException {
		try (x) {
			String who = x.getRemoteAddress().getAddress().getHostAddress();
			int[] bad = refusals.get(who);
			if (bad != null && bad[0] > 50) {
				answer(x, 429, new byte[0]);
				return;
			}
			byte[] body = read(x.getRequestBody());
			if (body == null) {
				answer(x, 413, new byte[0]);
				return;
			}
			if (!allowed(x, body)) {
				if (refusals.size() < 10_000) refusals.computeIfAbsent(who, k -> new int[1])[0]++;
				answer(x, 403, new byte[0]);
				return;
			}
			String path = x.getRequestURI().getPath(), method = x.getRequestMethod();
			if (path.equals("/v1/events") && method.equals("GET")) list(x);
			else if (path.equals("/v1/events") && method.equals("POST")) add(x, body);
			else if (path.matches("/v1/photo/[0-9a-f]{64}")) photo(x, method, path.substring(10), body);
			else answer(x, 404, new byte[0]);
		} catch (IOException e) {
			throw e;
		} catch (RuntimeException e) {
			answer(x, 400, new byte[0]);
		}
	}

	private static byte[] read(InputStream in) throws IOException {
		byte[] all = in.readNBytes(MAX_PHOTO + 1);
		return all.length > MAX_PHOTO ? null : all;
	}

	/** Every request is signed with the access code, so the code itself never travels. */
	private boolean allowed(HttpExchange x, byte[] body) {
		String time = x.getRequestHeaders().getFirst("X-Time"), auth = x.getRequestHeaders().getFirst("X-Auth");
		if (time == null || auth == null || !time.matches("\\d{1,16}") || Math.abs(System.currentTimeMillis() - Long.parseLong(time)) > CLOCK) return false;
		String owner = x.getRequestHeaders().getFirst("X-Owner");
		String text = x.getRequestMethod() + "\n" + x.getRequestURI() + "\n" + time + "\n" + (owner == null ? "" : owner) + "\n" + sha(body);
		try {
			Mac m = Mac.getInstance("HmacSHA256");
			m.init(new SecretKeySpec(token, "HmacSHA256"));
			return MessageDigest.isEqual(HexFormat.of().formatHex(m.doFinal(text.getBytes(StandardCharsets.UTF_8))).getBytes(StandardCharsets.US_ASCII), auth.getBytes(StandardCharsets.US_ASCII));
		} catch (GeneralSecurityException e) {
			return false;
		}
	}

	private void list(HttpExchange x) throws IOException {
		String q = x.getRequestURI().getQuery();
		int from = q != null && q.matches("after=\\d{1,9}") ? Integer.parseInt(q.substring(6)) : 0;
		ByteArrayOutputStream page = new ByteArrayOutputStream();
		DataOutputStream out = new DataOutputStream(page);
		synchronized (this) {
			out.writeInt(events.size());
			for (int i = from; i < events.size() && page.size() < PAGE; i++) {
				out.writeInt(events.get(i).length);
				out.write(events.get(i));
			}
		}
		answer(x, 200, page.toByteArray());
	}

	private synchronized void add(HttpExchange x, byte[] body) throws IOException {
		if (body.length < 1 || body.length > MAX_EVENT) {
			answer(x, 413, new byte[0]);
			return;
		}
		String id = sha(body);
		if (!known.contains(id)) {
			if (events.size() >= MAX_EVENTS) {
				answer(x, 507, new byte[0]);
				return;
			}
			byte[] line = java.nio.ByteBuffer.allocate(4 + body.length).putInt(body.length).put(body).array();
			Files.write(dir.resolve("eventi.bin"), line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			events.add(body);
			known.add(id);
		}
		answer(x, 200, new byte[0]);
	}

	private void photo(HttpExchange x, String method, String id, byte[] body) throws IOException {
		Path file = dir.resolve("foto").resolve(id);
		String owner = x.getRequestHeaders().getFirst("X-Owner");
		switch (method) {
			case "GET" -> {
				if (!Files.exists(file)) {
					answer(x, 404, new byte[0]);
					return;
				}
				byte[] all = Files.readAllBytes(file);
				answer(x, 200, Arrays.copyOfRange(all, 64, all.length));
			}
			// the file starts with the hash of a secret that only the author's phone knows
			case "POST" -> {
				if (!sha(body).equals(id) || owner == null || !owner.matches("[0-9a-f]{64}")) {
					answer(x, 400, new byte[0]);
					return;
				}
				synchronized (this) {
					if (!Files.exists(file)) {
						if (disk + body.length + 64 > MAX_DISK) {
							answer(x, 507, new byte[0]);
							return;
						}
						byte[] all = Arrays.copyOf(owner.getBytes(StandardCharsets.US_ASCII), 64 + body.length);
						System.arraycopy(body, 0, all, 64, body.length);
						Path tmp = dir.resolve("foto").resolve(id + ".tmp");
						Files.write(tmp, all);
						Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
						disk += all.length;
					}
				}
				answer(x, 200, new byte[0]);
			}
			case "DELETE" -> {
				synchronized (this) {
					if (Files.exists(file) && owner != null) {
						byte[] all = Files.readAllBytes(file);
						if (!sha(owner.getBytes(StandardCharsets.US_ASCII)).equals(new String(all, 0, 64, StandardCharsets.US_ASCII))) {
							answer(x, 403, new byte[0]);
							return;
						}
						Files.delete(file);
						disk -= all.length;
					}
				}
				answer(x, 200, new byte[0]);
			}
			default -> answer(x, 405, new byte[0]);
		}
	}

	private static void answer(HttpExchange x, int code, byte[] data) throws IOException {
		x.sendResponseHeaders(code, data.length == 0 ? -1 : data.length);
		if (data.length > 0) x.getResponseBody().write(data);
	}

	public static void main(String[] args) throws IOException {
		String port = args.length > 0 ? args[0] : System.getenv().getOrDefault("PORT", "8490");
		Path dir = Path.of(System.getenv().getOrDefault("PONTE_DATI", "ponte-dati"));
		System.setProperty("sun.net.httpserver.maxReqTime", "30");
		System.setProperty("sun.net.httpserver.maxRspTime", "60");
		Ponte ponte = new Ponte(dir);
		HttpServer server = HttpServer.create(new InetSocketAddress(Integer.parseInt(port)), 50);
		server.createContext("/", ponte::handle);
		server.setExecutor(Executors.newFixedThreadPool(16));
		server.start();
		Thread cleaner = new Thread(() -> {
			while (true) {
				try {
					Thread.sleep(600_000);
				} catch (InterruptedException e) {
					return;
				}
				ponte.refusals.clear();
			}
		});
		cleaner.setDaemon(true);
		cleaner.start();
		String code = new String(ponte.token, StandardCharsets.US_ASCII);
		System.out.println("Ponte Instacraft acceso sulla porta " + port + ". Post salvati: " + ponte.events.size());
		System.out.println("Copia questo link, metti l'indirizzo del ponte al posto di INDIRIZZO e incollalo in Instacraft sul tuo telefono:");
		System.out.println("http://INDIRIZZO:" + port + "/#" + code);
		System.out.println("Agli amici manda invece l'invito che copi dal telefono (Instacraft > profilo > Copia invito).");
	}
}
