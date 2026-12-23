package dev.resurgence.phone.client;

import dev.resurgence.phone.ResurgencePhone;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Direct, encrypted connection between two phones over UDP. Nothing passes through the Minecraft server.
 * Both players add each other's code; then both sides knock on the other's addresses until one gets through.
 * All the state of a peer belongs to the network thread; other threads only leave tasks for it.
 */
final class Link {
	private Link() {}

	interface Listener {
		void online(UUID friend, boolean online);
		void message(UUID friend, byte[] data);
		void video(UUID friend, byte[] jpeg);
		void audio(UUID friend, int seq, byte[] data);
		void places(UUID friend, List<String> addresses);
	}

	/** What a friend code contains. */
	record Code(byte[] key, String name, List<String> places) {}

	private static final String PREFIX = "ECHO1-";
	private static final int HELLO = 1, DATA = 2, HEAD = 18, PART = 1100, WINDOW = 48, MAX_MESSAGE = 400_000;
	private static final int PING = 1, PONG = 2, PIECE = 3, ACK = 4, VIDEO = 5, AUDIO = 6, REPORT = 7, BYE = 8;
	private static final byte MAGIC = (byte) 0xEC;
	private static final long SILENCE = 15_000;
	private static final String[][] STUN = {{"stun.cloudflare.com", "3478"}, {"stun.l.google.com", "19302"}};
	private static final int COOKIE = 0x2112A442;

	private static final class Piece {
		byte[] body;
		long sent;
	}

	private static final class Peer {
		final UUID id;
		final byte[] key, tag, secret, helloKey;
		final KeyPair eph;
		final byte[] ephRaw;
		final Set<InetSocketAddress> places = new LinkedHashSet<>();
		InetSocketAddress addr;
		byte[] theirEph, sendKey, recvKey;
		long counter, newest, seen, helloTime, lastHello, lastHeard, lastPing, eager;
		volatile boolean online;
		// reliable stream
		final ArrayDeque<byte[]> waiting = new ArrayDeque<>();
		final TreeMap<Integer, Piece> flying = new TreeMap<>();
		final Map<Integer, byte[]> early = new HashMap<>();
		byte[] current;
		int offset, nextSeq, wanted;
		ByteArrayOutputStream building = new ByteArrayOutputStream();
		boolean ackDue;
		// video
		int frameOut, frameIn = -1, frameParts, framesWhole, framesReported, reportFrame;
		long lastReport;
		volatile int pressure;
		byte[][] parts;

		Peer(byte[] key) throws GeneralSecurityException {
			this.key = key;
			id = Vault.idOf(key);
			tag = Arrays.copyOf(Vault.sha(key), 8);
			secret = Vault.agree(Vault.linkKey, key);
			helloKey = Vault.derive(secret, "echofono hello".getBytes(StandardCharsets.US_ASCII))[0];
			eph = Vault.newLinkPair();
			ephRaw = Vault.raw(eph.getPublic());
		}
	}

	private static final Map<UUID, Peer> PEERS = new ConcurrentHashMap<>();
	private static final ConcurrentLinkedQueue<Runnable> TASKS = new ConcurrentLinkedQueue<>();
	private static DatagramSocket socket;
	private static Listener listener;
	private static volatile String publicPlace;
	private static volatile long codeUntil;
	private static byte[] stunId;
	private static long stunSent;
	private static volatile List<InetSocketAddress> stunServers = List.of();
	private static byte[] myTag;
	private static volatile boolean closed;
	/** Share of packets thrown away, to try bad connections. Always 0 in the game. */
	static volatile double testLoss;

	/** Opens the socket on first use; players without friends never open it. */
	static synchronized void start(Listener to) {
		if (socket != null) return;
		listener = to;
		myTag = Arrays.copyOf(Vault.sha(Vault.linkPublic), 8);
		try {
			try {
				socket = new DatagramSocket(Store.settings.port);
			} catch (IOException busy) {
				socket = new DatagramSocket();
			}
			// the same port next time keeps old codes working with most routers
			if (Store.settings.port == 0) {
				Store.settings.port = socket.getLocalPort();
				Store.saveSettings();
			}
			socket.setReceiveBufferSize(1 << 19);
		} catch (IOException e) {
			ResurgencePhone.LOG.error("Cannot open the direct link", e);
			if (socket != null) socket.close();
			socket = null;
			return;
		}
		Store.IO.execute(() -> {
			List<InetSocketAddress> found = new ArrayList<>();
			for (String[] s : STUN) {
				InetSocketAddress a = new InetSocketAddress(s[0], Integer.parseInt(s[1]));
				if (!a.isUnresolved()) found.add(a);
			}
			stunServers = found;
		});
		Thread t = new Thread(Link::loop, "Resurgence Phone link");
		t.setDaemon(true);
		t.start();
	}

	// ---- called from the game ----

	/** The game is closing: tell the friends at once instead of letting them wait. */
	static void bye() {
		if (socket == null) return;
		CountDownLatch done = new CountDownLatch(1);
		TASKS.add(() -> {
			for (Peer p : PEERS.values()) if (p.online) for (int i = 0; i < 3; i++) secure(p, new byte[] {BYE});
			closed = true;
			done.countDown();
		});
		try {
			done.await(200, TimeUnit.MILLISECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	static boolean started() {
		return socket != null;
	}

	static boolean online(UUID friend) {
		Peer p = PEERS.get(friend);
		return p != null && p.online;
	}

	static void add(byte[] key, List<String> places, boolean eager) {
		TASKS.add(() -> {
			try {
				Peer p = PEERS.get(Vault.idOf(key));
				if (p == null) PEERS.put(Vault.idOf(key), p = new Peer(key));
				for (String s : places) {
					InetSocketAddress a = parse(s);
					if (a != null && p.places.size() < 16) p.places.add(a);
				}
				if (eager) p.eager = now() + 180_000;
			} catch (GeneralSecurityException e) {
				ResurgencePhone.LOG.warn("Friend key not usable", e);
			}
		});
	}

	static void remove(UUID friend) {
		TASKS.add(() -> PEERS.remove(friend));
	}

	/** Knocks often for a while: the player is looking at the contacts. */
	static void hurry() {
		TASKS.add(() -> PEERS.values().forEach(p -> p.eager = Math.max(p.eager, now() + 20_000)));
	}

	/** Queues a message that must arrive. Returns false when the friend is not connected. */
	static boolean send(UUID friend, byte[] message) {
		Peer p = PEERS.get(friend);
		if (p == null || !p.online || message.length > MAX_MESSAGE) return false;
		TASKS.add(() -> p.waiting.add(message));
		return true;
	}

	static void video(UUID friend, byte[] jpeg) {
		Peer p = PEERS.get(friend);
		if (p == null || jpeg.length > PART * 100) return;
		TASKS.add(() -> {
			int total = (jpeg.length + PART - 1) / PART, frame = p.frameOut++;
			for (int i = 0; i < total; i++) {
				int n = Math.min(PART, jpeg.length - i * PART);
				secure(p, ByteBuffer.allocate(7 + n).put((byte) VIDEO).putInt(frame).put((byte) i).put((byte) total).put(jpeg, i * PART, n).array());
			}
		});
	}

	/** How much the video should slow down: 0 none, 3 most. */
	static int pressure(UUID friend) {
		Peer p = PEERS.get(friend);
		return p == null ? 0 : p.pressure;
	}

	static void audio(UUID friend, int seq, byte[] data) {
		Peer p = PEERS.get(friend);
		if (p != null) TASKS.add(() -> secure(p, ByteBuffer.allocate(5 + data.length).put((byte) AUDIO).putInt(seq).put(data).array()));
	}

	// ---- codes ----

	/** True once the address seen from outside is known; before that the code only works in the same network. */
	static boolean reachable() {
		return publicPlace != null;
	}

	static void prepareCode() {
		codeUntil = now() + 900_000;
	}

	static String code(String name) {
		Set<String> places = new LinkedHashSet<>();
		if (publicPlace != null) places.add(publicPlace);
		try {
			for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
				if (!n.isUp() || n.isLoopback() || n.isVirtual()) continue;
				for (InetAddress a : Collections.list(n.getInetAddresses())) {
					boolean v4 = a instanceof Inet4Address && a.isSiteLocalAddress();
					boolean v6 = a instanceof Inet6Address && !a.isLinkLocalAddress() && !a.isSiteLocalAddress() && (a.getAddress()[0] & 0xE0) == 0x20;
					if (v4 || v6) places.add(text(new InetSocketAddress(a, socket.getLocalPort())));
				}
			}
		} catch (IOException e) {
			ResurgencePhone.LOG.warn("Cannot list the network addresses", e);
		}
		ByteBuffer b = ByteBuffer.allocate(1200);
		byte[] n = name.getBytes(StandardCharsets.UTF_8);
		b.put(Vault.linkPublic).put((byte) n.length).put(n);
		List<String> some = places.stream().limit(6).toList();
		b.put((byte) some.size());
		for (String s : some) {
			InetSocketAddress a = parse(s);
			byte[] raw = a.getAddress().getAddress();
			b.put((byte) raw.length).put(raw).putShort((short) a.getPort());
		}
		byte[] body = Arrays.copyOf(b.array(), b.position());
		return PREFIX + Vault.b64(Vault.join(body, Arrays.copyOf(Vault.sha(body), 3)));
	}

	/** Reads a friend's code; null when it is not one, damaged, or our own. */
	static Code read(String text) {
		try {
			String s = text.strip();
			if (!s.startsWith(PREFIX) || s.length() > 1600) return null;
			byte[] all = Vault.unb64(s.substring(PREFIX.length()));
			byte[] body = Arrays.copyOf(all, all.length - 3);
			if (!Arrays.equals(Arrays.copyOf(Vault.sha(body), 3), Arrays.copyOfRange(all, all.length - 3, all.length))) return null;
			ByteBuffer b = ByteBuffer.wrap(body);
			byte[] key = new byte[32];
			b.get(key);
			byte[] n = new byte[b.get()];
			b.get(n);
			List<String> places = new ArrayList<>();
			int count = b.get();
			for (int i = 0; i < count && i < 8; i++) {
				byte[] raw = new byte[b.get()];
				b.get(raw);
				places.add(text(new InetSocketAddress(InetAddress.getByAddress(raw), b.getShort() & 0xFFFF)));
			}
			if (Arrays.equals(key, Vault.linkPublic)) return null;
			String name = new String(n, StandardCharsets.UTF_8).replaceAll("[^A-Za-z0-9_]", "");
			return new Code(key, name.isEmpty() ? "?" : name, places);
		} catch (RuntimeException | IOException e) {
			return null;
		}
	}

	private static String text(InetSocketAddress a) {
		String h = a.getAddress().getHostAddress();
		int zone = h.indexOf('%');
		if (zone >= 0) h = h.substring(0, zone);
		return h + "|" + a.getPort();
	}

	private static InetSocketAddress parse(String s) {
		try {
			int i = s.lastIndexOf('|');
			String h = s.substring(0, i);
			if (!h.matches("[0-9a-fA-F.:]+")) return null; // addresses only, never a name to look up
			InetAddress a = InetAddress.getByName(h);
			int port = Integer.parseInt(s.substring(i + 1));
			return a.isMulticastAddress() || a.isAnyLocalAddress() || port < 1024 || port > 65535 ? null : new InetSocketAddress(a, port);
		} catch (RuntimeException | IOException e) {
			return null;
		}
	}

	// ---- network thread ----

	private static long now() {
		return System.nanoTime() / 1_000_000;
	}

	private static void loop() {
		byte[] buffer = new byte[2048];
		while (!closed) {
			try {
				for (Runnable r; (r = TASKS.poll()) != null;) r.run();
				if (closed) break;
				for (Peer p : PEERS.values()) turn(p);
				stun();
				socket.setSoTimeout(PEERS.values().stream().anyMatch(p -> p.online) ? 8 : 60);
				DatagramPacket in = new DatagramPacket(buffer, buffer.length);
				for (int i = 0; i < 64; i++) {
					in.setLength(buffer.length);
					try {
						socket.receive(in);
					} catch (SocketTimeoutException quiet) {
						break;
					}
					receive(Arrays.copyOf(buffer, in.getLength()), (InetSocketAddress) in.getSocketAddress());
					if (!TASKS.isEmpty()) break;
				}
			} catch (IOException e) {
				ResurgencePhone.LOG.debug("Link", e); // for example "port unreachable" while a friend is away
			} catch (RuntimeException | GeneralSecurityException e) {
				ResurgencePhone.LOG.warn("Direct link problem", e);
			}
		}
	}

	private static void turn(Peer p) throws GeneralSecurityException {
		long t = now();
		if (p.online && t - p.lastHeard > SILENCE) {
			p.online = false;
			listener.online(p.id, false);
		}
		if (!p.online) {
			if (t - p.lastHello > (t < p.eager ? 500 : 10_000)) {
				p.lastHello = t;
				Set<InetSocketAddress> to = new LinkedHashSet<>(p.places);
				if (p.addr != null) to.add(p.addr);
				for (InetSocketAddress a : to) hello(p, a);
			}
			return;
		}
		if (t - p.lastPing > 4000) {
			p.lastPing = t;
			secure(p, new byte[] {PING});
		}
		if (p.framesWhole > 0 && t - p.lastReport > 2000) {
			p.lastReport = t;
			secure(p, ByteBuffer.allocate(9).put((byte) REPORT).putInt(p.frameIn).putInt(p.framesWhole).array());
		}
		// fill the window, then repeat what was not confirmed
		while (p.flying.size() < WINDOW && (p.current != null || !p.waiting.isEmpty())) {
			if (p.current == null) {
				p.current = p.waiting.poll();
				p.offset = 0;
			}
			int n = Math.min(PART, p.current.length - p.offset);
			boolean last = p.offset + n >= p.current.length;
			Piece piece = new Piece();
			int seq = p.nextSeq++;
			piece.body = ByteBuffer.allocate(6 + n).put((byte) PIECE).putInt(seq).put((byte) (last ? 1 : 0)).put(p.current, p.offset, n).array();
			p.offset += n;
			if (last) p.current = null;
			p.flying.put(seq, piece);
		}
		int burst = 0;
		for (Piece piece : p.flying.values()) {
			if (t - piece.sent > 220 && burst++ < 16) {
				piece.sent = t;
				secure(p, piece.body);
			}
		}
		if (p.ackDue) {
			p.ackDue = false;
			long bits = 0;
			for (int i = 0; i < 64; i++) if (p.early.containsKey(p.wanted + 1 + i)) bits |= 1L << i;
			secure(p, ByteBuffer.allocate(13).put((byte) ACK).putInt(p.wanted).putLong(bits).array());
		}
	}

	private static void out(byte[] data, InetSocketAddress to) {
		if (testLoss > 0 && Math.random() < testLoss) return;
		try {
			socket.send(new DatagramPacket(data, data.length, to));
		} catch (IOException e) {
			ResurgencePhone.LOG.debug("Cannot reach an address", e);
		}
	}

	/** Knock: proves who we are to that friend only and offers a fresh key. */
	private static void hello(Peer p, InetSocketAddress to) {
		byte[] seen = p.theirEph == null ? new byte[8] : Arrays.copyOf(Vault.sha(p.theirEph), 8);
		ByteBuffer b = ByteBuffer.allocate(74).put(MAGIC).put((byte) HELLO).put(myTag).put(p.ephRaw).putLong(System.currentTimeMillis()).put(seen);
		b.put(Vault.mac(p.helloKey, Vault.linkPublic, Arrays.copyOf(b.array(), 58)), 0, 16);
		out(b.array(), to);
	}

	private static void secure(Peer p, byte[] body) {
		if (p.sendKey == null || p.addr == null) return;
		long c = ++p.counter;
		byte[] head = ByteBuffer.allocate(HEAD).put(MAGIC).put((byte) DATA).put(myTag).putLong(c).array();
		try {
			out(Vault.join(head, Vault.seal(p.sendKey, nonce(c), head, body)), p.addr);
		} catch (GeneralSecurityException e) {
			ResurgencePhone.LOG.warn("Cannot encrypt", e);
		}
	}

	private static byte[] nonce(long counter) {
		return ByteBuffer.allocate(12).putInt(0).putLong(counter).array();
	}

	private static void receive(byte[] d, InetSocketAddress from) throws GeneralSecurityException {
		if (d.length >= 20 && d[0] == 1 && d[1] == 1 && stunId != null) {
			stunAnswer(d);
			return;
		}
		if (d.length < HEAD + 16 || d[0] != MAGIC) return;
		byte[] tag = Arrays.copyOfRange(d, 2, 10);
		Peer p = null;
		for (Peer q : PEERS.values()) if (Arrays.equals(q.tag, tag)) p = q;
		if (p == null) return; // strangers get no answer at all
		if (d[1] == HELLO && d.length == 74) knocked(p, d, from);
		else if (d[1] == DATA) data(p, d, from);
	}

	private static void knocked(Peer p, byte[] d, InetSocketAddress from) throws GeneralSecurityException {
		byte[] proof = Arrays.copyOf(Vault.mac(p.helloKey, p.key, Arrays.copyOf(d, 58)), 16);
		if (!MessageDigest.isEqual(proof, Arrays.copyOfRange(d, 58, 74))) return;
		ByteBuffer b = ByteBuffer.wrap(d, 10, 48);
		byte[] eph = new byte[32], seen = new byte[8];
		b.get(eph);
		long time = b.getLong();
		b.get(seen);
		boolean fresh = !Arrays.equals(eph, p.theirEph);
		if (time < p.helloTime || fresh && time == p.helloTime) return; // an old knock sent again by someone else
		p.helloTime = time;
		if (fresh) {
			p.theirEph = eph;
			byte[] secret = Vault.join(p.secret, Vault.agree(p.eph.getPrivate(), eph));
			boolean first = Arrays.compareUnsigned(p.ephRaw, eph) < 0;
			byte[] order = first ? Vault.join(p.ephRaw, eph) : Vault.join(eph, p.ephRaw);
			byte[][] keys = Vault.derive(secret, Vault.join("echofono session".getBytes(StandardCharsets.US_ASCII), order));
			p.sendKey = keys[first ? 0 : 1];
			p.recvKey = keys[first ? 1 : 0];
			p.counter = p.newest = p.seen = 0;
			p.flying.clear();
			p.early.clear();
			p.waiting.clear();
			p.current = null;
			p.nextSeq = p.wanted = 0;
			p.building = new ByteArrayOutputStream();
			p.frameIn = -1;
			p.framesWhole = p.framesReported = p.reportFrame = p.frameOut = p.pressure = 0;
			if (p.online) {
				p.online = false;
				listener.online(p.id, false);
			}
		}
		if (!p.online) p.addr = from;
		boolean known = Arrays.equals(seen, Arrays.copyOf(Vault.sha(p.ephRaw), 8));
		if (!known || !p.online) {
			long t = now();
			if (t - p.lastHello > 60 || fresh) {
				p.lastHello = t;
				hello(p, from);
			}
		}
		if (known) alive(p);
	}

	private static void alive(Peer p) {
		p.lastHeard = now();
		if (p.online) return;
		p.online = true;
		if (p.addr != null) {
			// remember the address that worked, best first
			List<String> all = new ArrayList<>(List.of(text(p.addr)));
			for (InetSocketAddress a : p.places) if (!all.contains(text(a)) && all.size() < 8) all.add(text(a));
			listener.places(p.id, all);
		}
		listener.online(p.id, true);
	}

	private static void data(Peer p, byte[] d, InetSocketAddress from) {
		if (p.recvKey == null) return;
		long c = ByteBuffer.wrap(d, 10, 8).getLong();
		if (c <= p.newest - 64 || c <= p.newest && (p.seen >>> (p.newest - c) & 1) != 0) return;
		byte[] body;
		try {
			body = Vault.open(p.recvKey, nonce(c), Arrays.copyOf(d, HEAD), d, HEAD, d.length - HEAD);
		} catch (GeneralSecurityException e) {
			return;
		}
		if (c > p.newest) {
			long step = c - p.newest;
			p.seen = step > 63 ? 1 : p.seen << step | 1;
			p.newest = c;
			p.addr = from; // the friend's router may have changed the port
		} else {
			p.seen |= 1L << (p.newest - c);
		}
		alive(p);
		if (body.length == 0) return;
		ByteBuffer b = ByteBuffer.wrap(body, 1, body.length - 1);
		switch (body[0]) {
			case BYE -> p.lastHeard = now() - SILENCE - 1;
			case PING -> secure(p, new byte[] {PONG});
			case PIECE -> {
				if (body.length < 6) return;
				int seq = b.getInt();
				p.ackDue = true;
				if (seq - p.wanted < 0 || seq - p.wanted > WINDOW * 2) return;
				p.early.put(seq, body);
				for (byte[] next; (next = p.early.remove(p.wanted)) != null;) {
					p.wanted++;
					p.building.write(next, 6, next.length - 6);
					if (p.building.size() > MAX_MESSAGE) p.building.reset();
					if (next[5] == 1) {
						listener.message(p.id, p.building.toByteArray());
						p.building.reset();
					}
				}
			}
			case ACK -> {
				if (body.length < 13) return;
				int until = b.getInt();
				long bits = b.getLong();
				p.flying.keySet().removeIf(s -> s - until < 0 || s - until > 0 && s - until <= 64 && (bits >>> (s - until - 1) & 1) != 0);
			}
			case VIDEO -> {
				if (body.length < 8) return;
				int frame = b.getInt(), i = b.get(), total = b.get();
				if (total < 1 || total > 100 || i < 0 || i >= total || p.frameIn >= 0 && frame < p.frameIn) return;
				if (frame != p.frameIn || p.parts == null || p.parts.length != total) {
					p.frameIn = frame;
					p.parts = new byte[total][];
					p.frameParts = 0;
				}
				if (p.parts[i] != null) return;
				p.parts[i] = Arrays.copyOfRange(body, 7, body.length);
				if (++p.frameParts == total) {
					ByteArrayOutputStream all = new ByteArrayOutputStream();
					for (byte[] part : p.parts) all.writeBytes(part);
					p.framesWhole++;
					listener.video(p.id, all.toByteArray());
				}
			}
			case AUDIO -> {
				if (body.length > 5) listener.audio(p.id, b.getInt(), Arrays.copyOfRange(body, 5, body.length));
			}
			case REPORT -> {
				if (body.length < 9) return;
				int last = b.getInt(), whole = b.getInt();
				int sent = last - p.reportFrame, got = whole - p.framesReported;
				p.reportFrame = last;
				p.framesReported = whole;
				if (sent < 5 || got < 0) return;
				if (got < sent * 0.75) p.pressure = Math.min(3, p.pressure + 1);
				else if (got > sent * 0.93) p.pressure = Math.max(0, p.pressure - 1);
			}
			default -> { }
		}
	}

	// ---- address seen from outside ----

	/** Asks a public STUN server "which address do you see?", and keeps the router's door open while a code is in use. */
	private static void stun() {
		long t = now();
		boolean need = t < codeUntil || PEERS.values().stream().anyMatch(p -> !p.online && t < p.eager);
		if (!need || stunServers.isEmpty() || t - stunSent < (publicPlace == null ? 1500 : 20_000)) return;
		stunSent = t;
		stunId = Vault.random(12);
		byte[] ask = ByteBuffer.allocate(20).putShort((short) 1).putShort((short) 0).putInt(COOKIE).put(stunId).array();
		for (InetSocketAddress s : stunServers) out(ask, s);
	}

	private static void stunAnswer(byte[] d) {
		ByteBuffer b = ByteBuffer.wrap(d);
		if (b.getInt(4) != COOKIE || !Arrays.equals(Arrays.copyOfRange(d, 8, 20), stunId)) return;
		b.position(20);
		while (b.remaining() >= 4) {
			int type = b.getShort() & 0xFFFF, len = b.getShort() & 0xFFFF, at = b.position();
			if (len > b.remaining()) return;
			if (type == 0x0020 && (len == 8 || len == 20)) {
				int port = (b.getShort(at + 2) ^ COOKIE >>> 16) & 0xFFFF;
				byte[] ip = Arrays.copyOfRange(d, at + 4, at + len);
				for (int i = 0; i < ip.length; i++) ip[i] ^= d[4 + i];
				try {
					String place = text(new InetSocketAddress(InetAddress.getByAddress(ip), port));
					if (publicPlace == null || ip.length == 4) publicPlace = place;
				} catch (IOException e) {
					ResurgencePhone.LOG.debug("STUN", e);
				}
				return;
			}
			b.position(Math.min(b.limit(), at + (len + 3 & ~3)));
		}
	}
}
