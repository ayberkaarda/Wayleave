package dev.wayleave.tenants;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/** An API key at the only moment at which its secret is known. */
public record NewKey(String id, String secret) {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MIN_LENGTH = 32;

    /** A key of 256 random bits. */
    public static NewKey random() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return of("wl_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
    }

    /** A key that somebody else chose, for example in a secret store. */
    public static NewKey of(String secret) {
        if (secret.length() < MIN_LENGTH) {
            throw new IllegalArgumentException("A key needs at least %d characters.".formatted(MIN_LENGTH));
        }
        byte[] id = new byte[8];
        RANDOM.nextBytes(id);
        return new NewKey("key_" + HexFormat.of().formatHex(id), secret);
    }

    /** What is stored instead of the secret. */
    public byte[] hash() {
        return hash(secret);
    }

    static byte[] hash(String secret) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Without the secret, in case somebody logs it. */
    @Override
    public String toString() {
        return id;
    }
}
