package dev.wayleave.client;

import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** How old the state may be that answers a question. */
public final class Consistency {

    private static final Consistency FULL = new Consistency("FULL", null);
    private static final Consistency MINIMIZE_LATENCY = new Consistency("MINIMIZE_LATENCY", null);

    private final String mode;
    private final @Nullable String token;

    private Consistency(String mode, @Nullable String token) {
        this.mode = mode;
        this.token = token;
    }

    /** Everything that was written before the question. The default. */
    public static Consistency full() {
        return FULL;
    }

    /** At least the state that the token names, for content that was saved together with the token. */
    public static Consistency atLeast(String token) {
        return new Consistency("AT_LEAST", Objects.requireNonNull(token));
    }

    /** The fastest answer, a few seconds old. For showing things, not for doing them. */
    public static Consistency minimizeLatency() {
        return MINIMIZE_LATENCY;
    }

    Map<String, Object> json() {
        return token == null ? Map.of("mode", mode) : Map.of("mode", mode, "token", token);
    }
}
