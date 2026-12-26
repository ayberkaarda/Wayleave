package dev.wayleave.checks;

import dev.wayleave.domain.Check.Limits;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Limits of one check, and what is kept between checks. Reaching a limit is an error, never an answer.
 *
 * @param maxStaleness the greatest age of a state that a check may use if the client allows an older one
 * @param cacheSize roughly the memory for answers that are kept
 */
@ConfigurationProperties("wayleave.check")
record CheckProperties(int maxDepth, int maxSets, Duration maxStaleness, DataSize cacheSize) {

    private static final Duration LONGEST = Duration.ofSeconds(30);

    CheckProperties {
        if (maxStaleness.isNegative() || maxStaleness.compareTo(LONGEST) > 0) {
            throw new IllegalArgumentException("wayleave.check.max-staleness must be between 0 and " + LONGEST);
        }
    }

    Limits limits() {
        return new Limits(maxDepth, maxSets);
    }
}
