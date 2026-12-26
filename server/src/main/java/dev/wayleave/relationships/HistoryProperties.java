package dev.wayleave.relationships;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** How long states stay readable after they were replaced, and how often older ones are cleaned up. */
@ConfigurationProperties("wayleave.history")
record HistoryProperties(Duration retention, Duration cleanUpInterval, Duration expiryInterval) {

    private static final Duration SHORTEST = Duration.ofMinutes(1);

    HistoryProperties {
        // Checks may read a state that is a few seconds old. They would fail if it was cleaned up under them.
        if (retention.compareTo(SHORTEST) < 0) {
            throw new IllegalArgumentException("wayleave.history.retention must be at least " + SHORTEST);
        }
    }
}
