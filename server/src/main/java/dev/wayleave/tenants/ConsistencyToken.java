package dev.wayleave.tenants;

import dev.wayleave.web.ApiException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import org.springframework.http.HttpStatus;

/**
 * Names a state of a tenant for clients, which store it next to their own data and send it back later. It is not a
 * secret and grants nothing. It carries a mark of its tenant, so a mixed-up token is an error and not a wrong promise.
 */
public final class ConsistencyToken {

    private static final String PREFIX = "wt_";
    private static final int LENGTH = 3 * Long.BYTES;

    private ConsistencyToken() {}

    public static String of(long tenant, State state) {
        return PREFIX
                + Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(ByteBuffer.allocate(LENGTH)
                                .putLong(state.revision())
                                .putLong(state.expiredMicros())
                                .putLong(mark(tenant))
                                .array());
    }

    /** The state that the token names. */
    public static State state(long tenant, String token) {
        ByteBuffer bytes = bytes(token);
        long revision = bytes.getLong();
        long expiredMicros = bytes.getLong();
        if (revision < 0 || expiredMicros < 0 || bytes.getLong() != mark(tenant)) {
            throw invalid("This is not a consistency token of the tenant.");
        }
        return State.of(revision, expiredMicros);
    }

    private static ByteBuffer bytes(String token) {
        if (token.startsWith(PREFIX)) {
            try {
                byte[] bytes = Base64.getUrlDecoder().decode(token.substring(PREFIX.length()));
                if (bytes.length == LENGTH) {
                    return ByteBuffer.wrap(bytes);
                }
            } catch (IllegalArgumentException e) {
                throw invalid("This is not a consistency token.");
            }
        }
        throw invalid("This is not a consistency token.");
    }

    public static ApiException invalid(String detail) {
        return new ApiException(HttpStatus.BAD_REQUEST, "invalid_token", detail);
    }

    private static long mark(long tenant) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(("consistency token of tenant " + tenant).getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.wrap(hash).getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
