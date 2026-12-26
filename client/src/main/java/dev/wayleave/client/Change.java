package dev.wayleave.client;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** One change of a write, for a relationship like {@code document:roadmap#viewer@user:anna}. */
public final class Change {

    private final String operation;
    private final String relationship;
    private final @Nullable Instant expiresAt;

    private Change(String operation, String relationship, @Nullable Instant expiresAt) {
        this.operation = operation;
        this.relationship = relationship;
        this.expiresAt = expiresAt;
    }

    /** The write fails if the relationship exists. */
    public static Change create(String relationship) {
        return new Change("CREATE", relationship, null);
    }

    /** Creates the relationship unless it exists. */
    public static Change touch(String relationship) {
        return new Change("TOUCH", relationship, null);
    }

    /** Deletes the relationship if it exists. */
    public static Change delete(String relationship) {
        return new Change("DELETE", relationship, null);
    }

    /** The same, but the relationship ends by itself at this time. Not possible for a deletion. */
    public Change until(Instant end) {
        return new Change(operation, relationship, end);
    }

    Map<String, Object> json() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("operation", operation);
        json.put("relationship", relationship);
        if (expiresAt != null) {
            json.put("expiresAt", expiresAt.toString());
        }
        return json;
    }
}
