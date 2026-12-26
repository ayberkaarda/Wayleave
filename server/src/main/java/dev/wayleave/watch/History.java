package dev.wayleave.watch;

import dev.wayleave.relationships.RelationshipStore;
import dev.wayleave.relationships.RelationshipStore.Recorded;
import dev.wayleave.schemas.Schemas;
import dev.wayleave.tenants.ConsistencyToken;
import dev.wayleave.tenants.Revisions;
import dev.wayleave.tenants.Revisions.Taken;
import dev.wayleave.tenants.State;
import dev.wayleave.watch.WatchEvent.Change;
import dev.wayleave.watch.WatchEvent.Operation;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Reads what writes did from the rows that they left. Revisions become visible in their order, so there are no gaps. */
@Component
class History {

    /** Writes that are read at once. */
    private static final int BATCH = 20;

    private final Revisions revisions;
    private final RelationshipStore store;
    private final Schemas schemas;

    History(Revisions revisions, RelationshipStore store, Schemas schemas) {
        this.revisions = revisions;
        this.store = store;
        this.schemas = schemas;
    }

    /**
     * The next writes after a revision, none of them later than {@code latest}. The caller must ask {@link #isComplete}
     * afterwards.
     */
    List<WatchEvent> after(long tenant, long revision, long latest) {
        List<Taken> writes = revisions.after(tenant, revision, (int) Math.min(BATCH, latest - revision));
        if (writes.isEmpty()) {
            return List.of();
        }
        long last = writes.getLast().revision();
        Map<Long, List<Recorded>> changes =
                store.changes(tenant, revision, last).stream().collect(Collectors.groupingBy(Recorded::revision));
        Map<Long, Integer> versions = schemas.versions(tenant, revision, last);
        return writes.stream()
                .map(write -> new WatchEvent(
                        write.revision(),
                        ConsistencyToken.of(tenant, State.written(write.revision())),
                        write.at(),
                        versions.get(write.revision()),
                        changes.getOrDefault(write.revision(), List.of()).stream()
                                .map(one -> new Change(
                                        one.created() ? Operation.CREATED : Operation.DELETED,
                                        one.relationship(),
                                        one.expiresAt()))
                                .toList()))
                .toList();
    }

    /** Whether nothing that followed the revision has been cleaned up. */
    boolean isComplete(long tenant, long revision) {
        return revisions.isReadable(tenant, revision);
    }
}
