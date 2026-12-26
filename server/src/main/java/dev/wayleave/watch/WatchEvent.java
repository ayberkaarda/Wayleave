package dev.wayleave.watch;

import dev.wayleave.domain.Relationship;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Everything that one write did. Events are never split, so whoever applies them one by one always has a state that
 * existed.
 *
 * @param token names the state after the write, for checks and to go on from here
 * @param schemaVersion the version that the write put in force, or null
 */
public record WatchEvent(
        long revision, String token, Instant at, @Nullable Integer schemaVersion, List<Change> changes) {

    public enum Operation {
        CREATED,
        DELETED
    }

    /** Within one event deletions come first. */
    public record Change(
            Operation operation,
            Relationship relationship,
            @Nullable Instant expiresAt) {}
}
