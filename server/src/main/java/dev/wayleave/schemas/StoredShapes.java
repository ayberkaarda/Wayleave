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
}
