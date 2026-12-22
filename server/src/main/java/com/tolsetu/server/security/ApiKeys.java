package com.tolsetu.server.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Edge API keys are 32 random bytes (base64url). Only their SHA-256 is stored: a key that long needs no slow
 * password hash, and a hash allows an indexed lookup. Keys are never logged and never put in error messages.
 */
public final class ApiKeys {

	public static final String HEADER = "X-API-Key";

	/** Shorter keys are refused when a key is supplied from outside (dev), so a guessable key cannot be used. */
	public static final int MIN_SUPPLIED_LENGTH = 32;

	private static final SecureRandom RANDOM = new SecureRandom();

	private ApiKeys() {
	}

	public static String generate() {
		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	/** SHA-256 of the key as 64 lowercase hex characters (the {@code edge_api_key.key_hash} form). */
	public static String hash(String key) {
		try {
			return HexFormat.of()
				.formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is not available", ex);
		}
	}

}
