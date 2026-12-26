package dev.wayleave.client;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Everything that one write did, or only a new position if {@code changes} is empty and there is no schema version.
 *
 * @param token where to go on. Store it together with what you made of the event.
 * @param at when the write happened, or null for a position
 * @param schemaVersion the version that the write put in force, or null
 */
public record WatchEvent(
        long revision,
        String token,
        @Nullable Instant at,
        @Nullable Integer schemaVersion,
        List<RelationshipChange> changes) {

    /**
     * What happened to one relationship.
     *
     * @param created false if the relationship was deleted or ended
     */
    public record RelationshipChange(
            boolean created, String relationship, @Nullable Instant expiresAt) {}
}
