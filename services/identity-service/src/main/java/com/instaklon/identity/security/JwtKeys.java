package com.instaklon.identity.security;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The RSA keys behind access tokens (ADR-0010): one private key that signs, its public half, and the public halves of
 * keys that were rotated out and are still accepted for verification. Only public halves ever leave this class.
 */
public final class JwtKeys {

	private static final Base64.Encoder B64URL = Base64.getUrlEncoder().withoutPadding();
	private static final Pattern PEM_BLOCK = Pattern.compile("-----BEGIN ([A-Z ]+)-----([^-]*)-----END \\1-----");

	private final RSAPrivateCrtKey signingKey;
	private final RSAPublicKey publicKey;
	private final String kid;
	private final List<RSAPublicKey> previousPublicKeys;

	private JwtKeys(RSAPrivateCrtKey signingKey, String kid, List<RSAPublicKey> previousPublicKeys) {
		this.signingKey = signingKey;
		this.publicKey = publicHalf(signingKey);
		this.kid = (kid == null || kid.isBlank()) ? thumbprint(publicKey) : kid;
		this.previousPublicKeys = List.copyOf(previousPublicKeys);
	}

	/** A new in-memory key: for development and tests, where nothing is configured. */
	public static JwtKeys generate(String kid) {
		return generate(kid, List.of());
	}

	public static JwtKeys generate(String kid, List<RSAPublicKey> previousPublicKeys) {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(2048);
			KeyPair pair = generator.generateKeyPair();
			return new JwtKeys((RSAPrivateCrtKey) pair.getPrivate(), kid, previousPublicKeys);
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException("could not generate an RSA key", e);
		}
	}

	/**
	 * @param privateKeyPem a PKCS#8 PEM ("BEGIN PRIVATE KEY", what {@code openssl genpkey} writes); a literal backslash-n
	 *                      stands for a newline, so the PEM can travel in an environment variable
	 * @param kid           blank means the thumbprint of the public key
	 * @param previousPublicKeysPem zero or more "BEGIN PUBLIC KEY" blocks
	 */
	public static JwtKeys fromPem(String privateKeyPem, String kid, String previousPublicKeysPem) {
		RSAPrivateCrtKey privateKey;
		try {
			privateKey = (RSAPrivateCrtKey) KeyFactory.getInstance("RSA")
					.generatePrivate(new PKCS8EncodedKeySpec(derOf(privateKeyPem, "PRIVATE KEY")));
		}
		catch (GeneralSecurityException | RuntimeException e) {
			throw new IllegalStateException("the configured JWT private key is not a readable PKCS#8 RSA key "
					+ "(generate one with: openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048)", e);
		}
		List<RSAPublicKey> previous = fromPublicPem(previousPublicKeysPem);
		return new JwtKeys(privateKey, kid, previous);
	}

	/** Zero or more "BEGIN PUBLIC KEY" blocks (what {@code openssl pkey -pubout} writes). */
	public static List<RSAPublicKey> fromPublicPem(String pem) {
		List<RSAPublicKey> keys = new ArrayList<>();
		for (byte[] der : derBlocks(pem, "PUBLIC KEY")) {
			try {
				keys.add((RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der)));
			}
			catch (GeneralSecurityException | RuntimeException e) {
				throw new IllegalStateException("a configured previous JWT public key is not a readable RSA public key "
						+ "(export one with: openssl pkey -in old.pem -pubout)", e);
			}
		}
		return keys;
	}

	public PrivateKey signingKey() {
		return signingKey;
	}

	public RSAPublicKey publicKey() {
		return publicKey;
	}

	public String kid() {
		return kid;
	}

	public List<RSAPublicKey> previousPublicKeys() {
		return previousPublicKeys;
	}

	/** Every key a token may be verified with, the current one first. */
	public List<RSAPublicKey> verificationKeys() {
		List<RSAPublicKey> all = new ArrayList<>();
		all.add(publicKey);
		all.addAll(previousPublicKeys);
		return all;
	}

	/** The JSON Web Key Set (RFC 7517) of the public keys: no private parameter is ever put in. */
	public Map<String, Object> jwks() {
		List<Map<String, Object>> keys = new ArrayList<>();
		keys.add(jwk(kid, publicKey));
		for (RSAPublicKey previous : previousPublicKeys) {
			keys.add(jwk(thumbprint(previous), previous));
		}
		return Map.of("keys", keys);
	}

	private static Map<String, Object> jwk(String kid, RSAPublicKey key) {
		Map<String, Object> jwk = new LinkedHashMap<>();
		jwk.put("kty", "RSA");
		jwk.put("use", "sig");
		jwk.put("alg", "RS256");
		jwk.put("kid", kid);
		jwk.put("n", unsigned(key.getModulus()));
		jwk.put("e", unsigned(key.getPublicExponent()));
		return jwk;
	}

	/** The RFC 7638 thumbprint: a stable name for a key that does not depend on anyone choosing one. */
	public static String thumbprint(RSAPublicKey key) {
		String canonical = "{\"e\":\"" + unsigned(key.getPublicExponent()) + "\",\"kty\":\"RSA\",\"n\":\""
				+ unsigned(key.getModulus()) + "\"}";
		try {
			return B64URL.encodeToString(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	private static String unsigned(BigInteger value) {
		byte[] bytes = value.toByteArray();
		int start = bytes.length > 1 && bytes[0] == 0 ? 1 : 0;
		return B64URL.encodeToString(java.util.Arrays.copyOfRange(bytes, start, bytes.length));
	}

	private static RSAPublicKey publicHalf(RSAPrivateCrtKey key) {
		try {
			return (RSAPublicKey) KeyFactory.getInstance("RSA")
					.generatePublic(new RSAPublicKeySpec(key.getModulus(), key.getPublicExponent()));
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	private static byte[] derOf(String pem, String label) {
		List<byte[]> blocks = derBlocks(pem, label);
		if (blocks.size() != 1) {
			throw new IllegalArgumentException("expected exactly one " + label + " block");
		}
		return blocks.get(0);
	}

	private static List<byte[]> derBlocks(String pem, String label) {
		List<byte[]> blocks = new ArrayList<>();
		if (pem == null || pem.isBlank()) {
			return blocks;
		}
		Matcher matcher = PEM_BLOCK.matcher(pem.replace("\\n", "\n"));
		while (matcher.find()) {
			if (matcher.group(1).equals(label)) {
				blocks.add(Base64.getMimeDecoder().decode(matcher.group(2)));
			}
		}
		return blocks;
	}

}
