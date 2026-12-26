package dev.wayleave.tenants;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;

/**
 * One fixed state of a tenant: what exists at a revision, without what had expired until a moment. Nothing that is
 * written later and no time that passes changes what is in it.
 *
 * <p>A greater state is a later one: while a revision is the last one, the moment only goes forward.
 *
 * @param expired the last moment at which something expired, or {@link Instant#EPOCH}. All moments until the next one
 *     share a state. In microseconds, like the database.
 */
public record State(long revision, Instant expired) implements Comparable<State> {

    private static final Comparator<State> ORDER =
            Comparator.comparingLong(State::revision).thenComparing(State::expired);

    /** The state right after a write. */
    public static State written(long revision) {
        return new State(revision, Instant.EPOCH);
    }

    public static State of(long revision, long expiredMicros) {
        return new State(revision, Instant.EPOCH.plus(expiredMicros, ChronoUnit.MICROS));
    }

    public long expiredMicros() {
        return ChronoUnit.MICROS.between(Instant.EPOCH, expired);
    }

    @Override
    public int compareTo(State other) {
        return ORDER.compare(this, other);
    }
}
