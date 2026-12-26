package dev.wayleave.checks;

import dev.wayleave.domain.Check.Limits;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Limits of one check. Reaching one is an error, never an answer. */
@ConfigurationProperties("wayleave.check")
record CheckProperties(int maxDepth, int maxSets) {

    Limits limits() {
        return new Limits(maxDepth, maxSets);
    }
}
