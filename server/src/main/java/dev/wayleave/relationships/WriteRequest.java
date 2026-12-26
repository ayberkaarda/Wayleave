package dev.wayleave.relationships;

import dev.wayleave.domain.Relationship;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Changes that happen as a whole or not at all.
 *
 * @param preconditions what must be true before; otherwise nothing changes
 */
record WriteRequest(
        @Nullable @Size(max = MAX) List<@NotNull @Valid Precondition> preconditions,
        @NotEmpty @Size(max = MAX) List<@NotNull @Valid Change> changes) {

    static final int MAX = 1_000;

    enum Operation {
        /** Fails if the relationship exists. */
        CREATE,
        /** Creates the relationship unless it exists. */
        TOUCH,
        /** Deletes the relationship if it exists. */
        DELETE
    }

    record Change(@NotNull Operation operation, @NotNull Relationship relationship) {}

    record Precondition(@NotNull Boolean exists, @NotNull Relationship relationship) {}
}
