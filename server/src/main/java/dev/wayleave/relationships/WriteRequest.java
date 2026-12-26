package dev.wayleave.relationships;

import dev.wayleave.domain.Relationship;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Changes that happen as a whole or not at all.
 *
 * @param preconditions what must be true before; otherwise nothing changes
 */
public record WriteRequest(
        @Nullable @Size(max = MAX) List<@NotNull @Valid Precondition> preconditions,
        @NotEmpty @Size(max = MAX) List<@NotNull @Valid Change> changes) {

    static final int MAX = 1_000;

    public enum Operation {
        /** Fails if the relationship exists. */
        CREATE,
        /** Creates the relationship unless it exists. If it exists and expires at another time, that is changed. */
        TOUCH,
        /** Deletes the relationship if it exists. */
        DELETE
    }

    /**
     * One change.
     *
     * @param expiresAt when the relationship ends by itself, or null if it does not
     */
    public record Change(
            @NotNull Operation operation,
            @NotNull Relationship relationship,
            @Nullable Instant expiresAt) {

        private static final Instant LATEST = Instant.parse("9999-01-01T00:00:00Z");

        @AssertTrue(message = "is only possible for CREATE and TOUCH and before the year 9999")
        boolean isExpiresAt() {
            return expiresAt == null || (operation != Operation.DELETE && expiresAt.isBefore(LATEST));
        }
    }

    public record Precondition(
            @NotNull Boolean exists, @NotNull Relationship relationship) {}
}
