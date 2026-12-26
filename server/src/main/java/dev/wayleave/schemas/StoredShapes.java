package dev.wayleave.schemas;

import dev.wayleave.domain.Relationship;
import java.time.Instant;
import java.util.List;

/** One example of each kind of relationship that a tenant has now. */
public interface StoredShapes {

    /**
     * One example of each kind.
     *
     * @param expired what ends until this moment no longer counts
     */
    List<Relationship> examples(long tenant, Instant expired);

    /** Deletes what has expired as a part of the write that is taking this revision. */
    void dropExpired(long tenant, long revision);
}
