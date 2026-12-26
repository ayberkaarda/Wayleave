package dev.wayleave.checks;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.Caller.Latest;
import dev.wayleave.tenants.ConsistencyToken;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Chooses the state that answers a question. With writes all the time every moment has its own state, and no answer
 * would ever be used twice. So checks that allow it share one state for a few seconds.
 */
@Component
class Snapshots {

    private final Cache<Long, Latest> shared;
    private final long maxStaleness;

    Snapshots(CheckProperties properties) {
        this.maxStaleness = properties.maxStaleness().toNanos();
        this.shared = Caffeine.newBuilder()
                .expireAfterWrite(properties.maxStaleness())
                .maximumSize(100_000)
                .build();
    }

    long choose(Caller caller, Consistency consistency) {
        return switch (consistency.mode()) {
            case FULL -> caller.latest().revision();
            case AT_LEAST ->
                shared(caller, ConsistencyToken.revision(caller, Objects.requireNonNull(consistency.token())));
            case MINIMIZE_LATENCY -> shared(caller, 0);
        };
    }

    /** The shared state if it is young enough and has the revision. If not, the latest state is shared from now on. */
    private long shared(Caller caller, long atLeast) {
        Latest latest = caller.latest();
        long now = System.nanoTime();
        Latest known = shared.getIfPresent(caller.tenant());
        if (known != null && known.revision() >= atLeast && now - known.readAt() <= maxStaleness) {
            return known.revision();
        }
        // A request can be slow between reading the revision and this line, so the later reading wins.
        shared.asMap().merge(caller.tenant(), latest, (one, other) -> one.readAt() - other.readAt() > 0 ? one : other);
        return latest.revision();
    }
}
