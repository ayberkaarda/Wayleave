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

    private ConsistencyToken() {}

    public static String of(long tenant, long revision) {
        return PREFIX
                + Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(ByteBuffer.allocate(2 * Long.BYTES)
                                .putLong(revision)
                                .putLong(mark(tenant))
                                .array());
    }

    /** The revision that the token names, which is not later than the latest one. */
    public static long revision(Caller caller, String token) {
        ByteBuffer bytes = bytes(token);
        long revision = bytes.getLong();
        if (revision < 0 || bytes.getLong() != mark(caller.tenant())) {
            throw invalid("This is not a consistency token of the tenant.");
        }
        if (revision > caller.latest().revision()) {
            // Only possible if the database lost writes. The state that the client asks for does not exist.
            throw invalid("The consistency token names a state that does not exist.");
        }
        return revision;
    }

    private static ByteBuffer bytes(String token) {
        if (token.startsWith(PREFIX)) {
            try {
                byte[] bytes = Base64.getUrlDecoder().decode(token.substring(PREFIX.length()));
                if (bytes.length == 2 * Long.BYTES) {
                    return ByteBuffer.wrap(bytes);
                }
            } catch (IllegalArgumentException e) {
                throw invalid("This is not a consistency token.");
            }
        }
        throw invalid("This is not a consistency token.");
    }

    private static ApiException invalid(String detail) {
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
