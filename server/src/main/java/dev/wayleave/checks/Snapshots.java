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

    private static final long MAX_WAIT = Duration.ofSeconds(1).toNanos();

    private final Cache<Long, Latest> shared;
    private final Revisions revisions;
    private final long maxStaleness;

    Snapshots(CheckProperties properties, Revisions revisions) {
        this.revisions = revisions;
        this.maxStaleness = properties.maxStaleness().toNanos();
        this.shared = Caffeine.newBuilder()
                .expireAfterWrite(properties.maxStaleness())
                .maximumSize(100_000)
                .build();
    }

    State choose(Caller caller, Consistency consistency) {
        // The key is looked up when a request begins. If the rest of it was slow, that is too long ago.
        Latest latest = System.nanoTime() - caller.latest().readAt() > MAX_WAIT
                ? revisions.latest(caller.tenant())
                : caller.latest();
        return switch (consistency.mode()) {
            case FULL -> latest.state();
            case MINIMIZE_LATENCY -> shared(caller.tenant(), latest, 0);
            case AT_LEAST -> {
                long wanted = ConsistencyToken.revision(caller.tenant(), Objects.requireNonNull(consistency.token()));
                if (wanted > latest.state().revision()) {
                    // The write may have ended after this request had begun.
                    latest = revisions.latest(caller.tenant());
                }
                if (wanted > latest.state().revision()) {
                    // Only possible if the database lost writes. The state that the client asks for does not exist.
                    throw ConsistencyToken.invalid("The consistency token names a state that does not exist.");
                }
                yield shared(caller.tenant(), latest, wanted);
            }
        };
    }

    /** The shared state if it is young enough and has the revision. If not, the latest state is shared from now on. */
    private State shared(long tenant, Latest latest, long atLeast) {
        Latest known = shared.getIfPresent(tenant);
        if (known != null
                && known.state().revision() >= atLeast
                && System.nanoTime() - known.readAt() <= maxStaleness) {
            return known.state();
        }
        // Another request may have read the revision later than this one.
        shared.asMap().merge(tenant, latest, (one, other) -> one.readAt() - other.readAt() > 0 ? one : other);
        return latest.state();
    }
}
