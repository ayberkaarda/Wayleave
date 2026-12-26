package dev.wayleave.schemas;

import dev.wayleave.domain.Relationship;
import java.util.List;

/** One example of each kind of relationship that a tenant has now. */
public interface StoredShapes {

    List<Relationship> examples(long tenant);

    /** Deletes what has expired as a part of the write that is taking this revision. */
    void dropExpired(long tenant, long revision);
}
