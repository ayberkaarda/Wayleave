package dev.wayleave.checks;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.Caller.Latest;
import dev.wayleave.tenants.ConsistencyToken;
import dev.wayleave.tenants.Revisions;
import dev.wayleave.tenants.State;
import java.time.Duration;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Chooses the state that answers a question. With writes all the time every moment has its own state, and no answer
 * would ever be used twice. So checks that allow it share one state for a few seconds.
 */
@Component
class Snapshots {

    private static final Duration MAX_WAIT = Duration.ofSeconds(1);

    private final Cache<Long, Latest> shared;
    private final Revisions revisions;
    private final long maxStaleness;
    private final long maxWait;

    Snapshots(CheckProperties properties, Revisions revisions) {
        this.revisions = revisions;
        this.maxStaleness = properties.maxStaleness().toNanos();
        this.maxWait = Math.min(MAX_WAIT.toNanos(), maxStaleness);
        this.shared = Caffeine.newBuilder()
                .expireAfterWrite(properties.maxStaleness())
                .maximumSize(100_000)
                .build();
    }

    State choose(Caller caller, Consistency consistency) {
        // The key is looked up when a request begins. If the rest of it was slow, that is too long ago.
        Latest latest = System.nanoTime() - caller.latest().readAt() > maxWait
                ? revisions.latest(caller.tenant())
                : caller.latest();
        return switch (consistency.mode()) {
            case FULL -> latest.state();
            case MINIMIZE_LATENCY -> shared(caller.tenant(), latest, State.written(0));
            case AT_LEAST -> {
                State wanted = ConsistencyToken.state(caller.tenant(), Objects.requireNonNull(consistency.token()));
                if (wanted.compareTo(latest.state()) > 0) {
                    // The write or the relationship may have ended after this request had begun.
                    latest = revisions.latest(caller.tenant());
                }
                if (wanted.compareTo(latest.state()) > 0) {
                    // Only possible if the database lost writes. The state that the client asks for does not exist.
                    throw ConsistencyToken.invalid("The consistency token names a state that does not exist.");
                }
                yield shared(caller.tenant(), latest, wanted);
            }
        };
    }

    /** The shared state if it is young enough and not before {@code atLeast}. If not, the latest state is shared from now on. */
    private State shared(long tenant, Latest latest, State atLeast) {
        Latest known = shared.getIfPresent(tenant);
        if (known != null
                && known.state().compareTo(atLeast) >= 0
                && System.nanoTime() - known.readAt() <= maxStaleness) {
            return known.state();
        }
        // Another request may have read the revision later than this one.
        shared.asMap().merge(tenant, latest, (one, other) -> one.readAt() - other.readAt() > 0 ? one : other);
        return latest.state();
    }
}
