package dev.wayleave.checks;

import dev.wayleave.tenants.CursorKeys;
import dev.wayleave.tenants.State;
import dev.wayleave.web.ApiException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Where the next page begins. It names the state of the first page, so all pages together are one consistent list. It is
 * signed together with the question: with another question it would leave out the beginning of the list without a sign.
 */
record ListCursor(State state, String after) {

    private static final String PREFIX = "wc_";
    private static final int SIGNATURE = 32;

    @Component
    static class Codec {

        private final CursorKeys keys;

        Codec(CursorKeys keys) {
            this.keys = keys;
        }

        /** @param question everything that the list depends on */
        String write(long tenant, String question, ListCursor cursor) {
            byte[] after = cursor.after().getBytes(StandardCharsets.UTF_8);
            return PREFIX
                    + Base64.getUrlEncoder()
                            .withoutPadding()
                            .encodeToString(ByteBuffer.allocate(SIGNATURE + 2 * Long.BYTES + after.length)
                                    .put(signature(tenant, question, cursor))
                                    .putLong(cursor.state().revision())
                                    .putLong(cursor.state().expiredMicros())
                                    .put(after)
                                    .array());
        }

        ListCursor read(long tenant, String question, String text) {
            byte[] bytes;
            try {
                bytes = Base64.getUrlDecoder().decode(text.startsWith(PREFIX) ? text.substring(PREFIX.length()) : "");
            } catch (IllegalArgumentException e) {
                throw invalid();
            }
            if (bytes.length < SIGNATURE + 2 * Long.BYTES) {
                throw invalid();
            }
            ByteBuffer parts = ByteBuffer.wrap(bytes);
            byte[] signature = new byte[SIGNATURE];
            parts.get(signature);
            long revision = parts.getLong();
            long expiredMicros = parts.getLong();
            if (revision < 0 || expiredMicros < 0) {
                // Never written, and the extremes cannot be turned into a moment and back.
                throw invalid();
            }
            State state = State.of(revision, expiredMicros);
            ListCursor cursor =
                    new ListCursor(state, StandardCharsets.UTF_8.decode(parts).toString());
            if (!MessageDigest.isEqual(signature, signature(tenant, question, cursor))) {
                throw invalid();
            }
            return cursor;
        }

        private byte[] signature(long tenant, String question, ListCursor cursor) {
            return keys.sign(
                    tenant,
                    String.join(
                            "\n",
                            question,
                            Long.toString(cursor.state().revision()),
                            Long.toString(cursor.state().expiredMicros()),
                            cursor.after()));
        }
    }

    private static ApiException invalid() {
        return new ApiException(
                HttpStatus.BAD_REQUEST, "invalid_cursor", "This is not a cursor of the tenant for this question.");
    }
}
