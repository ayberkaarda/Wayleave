package dev.wayleave.checks;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;

/** How old the state may be that answers a question (docs/adr/0006). */
public record Consistency(@NotNull Mode mode, @Nullable String token) {

    public enum Mode {
        /** Everything that was written before the request was sent. */
        FULL,
        /** At least the state that the token names. */
        AT_LEAST,
        /** A state of the last few seconds that other checks use too, so the answer is probably known already. */
        MINIMIZE_LATENCY
    }

    static final Consistency DEFAULT = new Consistency(Mode.FULL, null);

    @AssertTrue(message = "is needed for AT_LEAST and for nothing else")
    boolean isToken() {
        return mode == null || (mode == Mode.AT_LEAST) == (token != null);
    }
}
