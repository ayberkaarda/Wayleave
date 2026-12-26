package dev.wayleave.schemas;

import dev.wayleave.domain.Relationship;
import java.util.List;

/** One example of each kind of relationship that a tenant has now. */
public interface StoredShapes {

    List<Relationship> examples(long tenant);
}
