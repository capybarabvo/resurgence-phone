package dev.resurgence.phone.client;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Keys of this player and the few cryptographic operations the phone needs, all from the Java library. */
final class Vault {
	private Vault() {}

	static final SecureRandom RANDOM = new SecureRandom();
	private static final byte[] X_HEAD = HexFormat.of().parseHex("302a300506032b656e032100");
	private static final byte[] ED_HEAD = HexFormat.of().parseHex("302a300506032b6570032100");

	/** Saved in identity.json. */
	static final class Identity {
		String linkPrivate, linkPublic, signPrivate, signPublic;
	}

	static PrivateKey linkKey, signKey;
	static byte[] linkPublic, signPublic;
	static Identity identity;

	static void load() {
		use(Store.readIdentity());
	}

	/** Null makes a new one. */
	static void use(Identity id) {
		try {
			if (id == null || id.linkPrivate == null) {
				id = new Identity();
				KeyPair link = newLinkPair(), sign = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
				id.linkPrivate = b64(link.getPrivate().getEncoded());
				id.linkPublic = b64(raw(link.getPublic()));
				id.signPrivate = b64(sign.getPrivate().getEncoded());
				id.signPublic = b64(raw(sign.getPublic()));
				Store.writeIdentity(id);
			}
			linkKey = KeyFactory.getInstance("X25519").generatePrivate(new PKCS8EncodedKeySpec(unb64(id.linkPrivate)));
			signKey = KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(unb64(id.signPrivate)));
			linkPublic = unb64(id.linkPublic);
			signPublic = unb64(id.signPublic);
			identity = id;
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("Resurgence Phone cannot prepare its keys", e);
		}
	}

	static KeyPair newLinkPair() throws GeneralSecurityException {
		return KeyPairGenerator.getInstance("X25519").generateKeyPair();
	}

	static byte[] raw(PublicKey key) {
		byte[] all = key.getEncoded();
		return Arrays.copyOfRange(all, all.length - 32, all.length);
	}

	static byte[] agree(PrivateKey mine, byte[] theirs) throws GeneralSecurityException {
		KeyAgreement ka = KeyAgreement.getInstance("X25519");
		ka.init(mine);
		ka.doPhase(KeyFactory.getInstance("X25519").generatePublic(new X509EncodedKeySpec(join(X_HEAD, theirs))), true);
		return ka.generateSecret();
	}

	static byte[] mac(byte[] key, byte[]... parts) {
		try {
			Mac m = Mac.getInstance("HmacSHA256");
			m.init(new SecretKeySpec(key, "HmacSHA256"));
			for (byte[] p : parts) m.update(p);
			return m.doFinal();
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Two independent 32 byte keys from one secret (HKDF with SHA-256). */
	static byte[][] derive(byte[] secret, byte[] info) {
		byte[] prk = mac(new byte[32], secret);
		byte[] a = mac(prk, info, new byte[] {1});
		return new byte[][] {a, mac(prk, a, info, new byte[] {2})};
	}

	static byte[] seal(byte[] key, byte[] nonce, byte[] aad, byte[] data) throws GeneralSecurityException {
		return cipher(Cipher.ENCRYPT_MODE, key, nonce, aad, data, 0, data.length);
	}

	static byte[] open(byte[] key, byte[] nonce, byte[] aad, byte[] data, int from, int length) throws GeneralSecurityException {
		return cipher(Cipher.DECRYPT_MODE, key, nonce, aad, data, from, length);
	}

	private static byte[] cipher(int mode, byte[] key, byte[] nonce, byte[] aad, byte[] data, int from, int length) throws GeneralSecurityException {
		Cipher c = Cipher.getInstance("ChaCha20-Poly1305");
		c.init(mode, new SecretKeySpec(key, "ChaCha20"), new IvParameterSpec(nonce));
		c.updateAAD(aad);
		return c.doFinal(data, from, length);
	}

	static byte[] sign(byte[] data) throws GeneralSecurityException {
		Signature s = Signature.getInstance("Ed25519");
		s.initSign(signKey);
		s.update(data);
		return s.sign();
	}

	static boolean verify(byte[] key, byte[] data, byte[] signature) {
		try {
			Signature s = Signature.getInstance("Ed25519");
			s.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(join(ED_HEAD, key))));
			s.update(data);
			return s.verify(signature);
		} catch (GeneralSecurityException | RuntimeException e) {
			return false;
		}
	}

	static byte[] sha(byte[]... parts) {
		try {
			MessageDigest d = MessageDigest.getInstance("SHA-256");
			for (byte[] p : parts) d.update(p);
			return d.digest();
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Friends are known by their key, not by their Minecraft account. */
	static UUID idOf(byte[] publicKey) {
		ByteBuffer b = ByteBuffer.wrap(sha(publicKey));
		return new UUID(b.getLong(), b.getLong());
	}

	static byte[] join(byte[] a, byte[] b) {
		byte[] out = Arrays.copyOf(a, a.length + b.length);
		System.arraycopy(b, 0, out, a.length, b.length);
		return out;
	}

	static byte[] random(int n) {
		byte[] out = new byte[n];
		RANDOM.nextBytes(out);
		return out;
	}

	static String b64(byte[] data) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
	}

	static byte[] unb64(String s) {
		return Base64.getUrlDecoder().decode(s);
	}
}
