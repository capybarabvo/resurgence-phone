package dev.resurgence.phone.client;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import dev.resurgence.phone.ResurgencePhone;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The line to the bridge on the internet. It carries friend requests, the addresses two friends tell each other, and
 * the packets of group members who are not friends. All of it is sealed here: the bridge knows only the public keys.
 * The rest of the phone does not need it.
 */
final class Bridge {
	private Bridge() {}

	/** Published from the folder ponte-cloudflare. */
	static final String HOME = "https://resurgence-phone.resurgence-phone-ponte.workers.dev";
	private static final int HELLO = 0, READY = 1, SIGNAL = 2, LETTER = 3, RELAY = 4, ABSENT = 5, MAX_IN = 60_000, MAX_WAITING = 120;
	private static final Gson GSON = new Gson();

	/** The readable part of a signal. */
	static final class Signal {
		String kind, name;
		UUID game;
		long time;
		boolean reply;
		List<String> places;
	}

	private static final ScheduledExecutorService LINE = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "Resurgence Phone bridge");
		t.setDaemon(true);
		return t;
	});
	private static HttpClient http;
	private static volatile WebSocket socket;
	private static volatile boolean ready, started;
	private static volatile long heard;
	private static int failures;

	private record Packet(byte[] data, boolean urgent) {}

	private static final ConcurrentLinkedQueue<Packet> OUT = new ConcurrentLinkedQueue<>();
	private static final AtomicInteger WAITING = new AtomicInteger();
	private static boolean sending;

	static String base() {
		return Store.settings.bridge.isEmpty() ? HOME : Store.settings.bridge;
	}

	static boolean ready() {
		return ready;
	}

	/** Packets not sent yet: when it grows the line is too slow for what passes on it. */
	static int waiting() {
		return WAITING.get();
	}

	static synchronized void start() {
		if (started) return;
		started = true;
		LINE.execute(Bridge::connect);
		LINE.scheduleWithFixedDelay(Bridge::watch, 25, 25, TimeUnit.SECONDS);
	}

	/** The player is looking at the friends: do not wait for the next attempt. */
	static void hurry() {
		if (started && !ready) LINE.execute(() -> {
			if (socket == null && failures > 0) {
				failures = 0;
				connect();
			}
		});
	}

	private static void connect() {
		if (socket != null) return;
		try {
			if (http == null) http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
			URI at = URI.create(base().replaceFirst("^http", "ws") + "/v2/phone");
			heard = System.nanoTime();
			socket = http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(8)).buildAsync(at, new Ear()).get(10, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (Exception e) {
			ResurgencePhone.LOG.debug("Bridge not reachable", e);
			again();
		}
	}

	private static void again() {
		socket = null;
		failures++;
		LINE.schedule(() -> {
			if (failures > 0) connect();
		}, Math.min(120, 3L << Math.min(failures, 6)), TimeUnit.SECONDS);
	}

	private static void watch() {
		WebSocket s = socket;
		if (s == null) return;
		if (System.nanoTime() - heard > 70_000_000_000L) {
			s.abort();
			lost(s);
			return;
		}
		s.sendPing(ByteBuffer.allocate(0)).exceptionally(e -> null);
	}

	private static void lost(WebSocket s) {
		LINE.execute(() -> {
			if (s != socket) return;
			boolean was = ready;
			ready = false;
			synchronized (OUT) {
				OUT.clear();
				WAITING.set(0);
				sending = false;
			}
			again();
			if (was) Friends.onBridge(false);
		});
	}

	private static final class Ear implements WebSocket.Listener {
		private final ByteArrayOutputStream whole = new ByteArrayOutputStream();

		@Override
		public CompletionStage<?> onBinary(WebSocket s, ByteBuffer data, boolean last) {
			heard = System.nanoTime();
			byte[] part = new byte[data.remaining()];
			data.get(part);
			if (whole.size() + part.length <= MAX_IN) whole.writeBytes(part);
			if (last) {
				byte[] all = whole.toByteArray();
				whole.reset();
				try {
					if (all.length > 0) receive(s, all);
				} catch (GeneralSecurityException | RuntimeException e) {
					ResurgencePhone.LOG.debug("Bridge packet not usable", e);
				}
			}
			s.request(1);
			return null;
		}

		@Override
		public CompletionStage<?> onPong(WebSocket s, ByteBuffer data) {
			heard = System.nanoTime();
			s.request(1);
			return null;
		}

		@Override
		public CompletionStage<?> onClose(WebSocket s, int code, String reason) {
			ResurgencePhone.LOG.debug("Bridge closed the line: {} {}", code, reason);
			lost(s);
			return null;
		}

		@Override
		public void onError(WebSocket s, Throwable error) {
			ResurgencePhone.LOG.debug("Bridge line broken", error);
			lost(s);
		}
	}

	private static void receive(WebSocket s, byte[] d) throws GeneralSecurityException {
		if (d[0] == HELLO && d.length == 33) {
			byte[] theirs = Arrays.copyOfRange(d, 1, 33);
			byte[] proof = Vault.mac(Vault.agree(Vault.linkKey, theirs), "resurgence bridge 1".getBytes(StandardCharsets.US_ASCII), theirs, Vault.linkPublic);
			s.sendBinary(ByteBuffer.wrap(Vault.join(Vault.join(new byte[] {HELLO}, Vault.linkPublic), proof)), true);
		} else if (d[0] == READY) {
			LINE.execute(() -> {
				if (s != socket) return;
				failures = 0;
				ready = true;
				Friends.onBridge(true);
			});
		} else if (d[0] == SIGNAL && d.length > 33) {
			byte[] from = Arrays.copyOfRange(d, 1, 33);
			Signal in = open(from, Arrays.copyOfRange(d, 33, d.length));
			if (in != null && in.kind != null) Friends.onSignal(from, in);
		} else if (d[0] == RELAY && d.length > 33) {
			Link.fromBridge(Vault.idOf(Arrays.copyOfRange(d, 1, 33)), Arrays.copyOfRange(d, 33, d.length));
		} else if (d[0] == ABSENT && d.length == 17) {
			ByteBuffer b = ByteBuffer.wrap(d, 1, 16);
			Link.absent(new UUID(b.getLong(), b.getLong()));
		}
	}

	// ---- sending ----

	/** With "keep" the bridge holds it until the other phone comes back. Returns false when the bridge is off. */
	static boolean signal(byte[] to, Signal s, boolean keep) {
		if (!ready) return false;
		s.time = System.currentTimeMillis();
		try {
			byte[] nonce = Vault.random(12), body = GSON.toJson(s).getBytes(StandardCharsets.UTF_8);
			byte[] sealed = Vault.join(nonce, Vault.seal(key(to), nonce, Vault.join(Vault.linkPublic, to), body));
			return put(keep ? LETTER : SIGNAL, Vault.idOf(to), sealed, true);
		} catch (GeneralSecurityException e) {
			ResurgencePhone.LOG.warn("Cannot seal a signal", e);
			return false;
		}
	}

	private static Signal open(byte[] from, byte[] d) throws GeneralSecurityException {
		if (d.length < 28) return null;
		byte[] body = Vault.open(key(from), Arrays.copyOf(d, 12), Vault.join(from, Vault.linkPublic), d, 12, d.length - 12);
		try {
			return GSON.fromJson(new String(body, StandardCharsets.UTF_8), Signal.class);
		} catch (JsonParseException e) {
			return null;
		}
	}

	private static byte[] key(byte[] other) throws GeneralSecurityException {
		return Vault.derive(Vault.agree(Vault.linkKey, other), "resurgence signal 1".getBytes(StandardCharsets.US_ASCII))[0];
	}

	/** Passes on a packet of the direct link, already sealed. */
	static void relay(UUID to, byte[] packet) {
		if (ready) put(RELAY, to, packet, false);
	}

	private static boolean put(int kind, UUID to, byte[] body, boolean urgent) {
		if (!urgent && WAITING.get() > MAX_WAITING) return false; // old voice is worth nothing
		OUT.add(new Packet(ByteBuffer.allocate(17 + body.length).put((byte) kind).putLong(to.getMostSignificantBits()).putLong(to.getLeastSignificantBits()).put(body).array(), urgent));
		WAITING.incrementAndGet();
		pump();
		return true;
	}

	/** A WebSocket takes one message at a time. */
	private static void pump() {
		Packet p;
		WebSocket s = socket;
		synchronized (OUT) {
			if (sending || s == null) return;
			p = OUT.poll();
			if (p == null) return;
			WAITING.decrementAndGet();
			sending = true;
		}
		s.sendBinary(ByteBuffer.wrap(p.data), true).whenComplete((ok, error) -> {
			synchronized (OUT) {
				sending = false;
			}
			if (error == null) pump();
			else lost(s);
		});
	}
}
