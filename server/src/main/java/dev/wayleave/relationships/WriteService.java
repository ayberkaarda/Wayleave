package dev.wayleave.relationships;

import dev.wayleave.domain.Relationship;
import dev.wayleave.domain.Schema;
import dev.wayleave.relationships.WriteRequest.Change;
import dev.wayleave.relationships.WriteRequest.Operation;
import dev.wayleave.relationships.WriteRequest.Precondition;
import dev.wayleave.schemas.Schemas;
import dev.wayleave.tenants.Revisions;
import dev.wayleave.web.ApiException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class WriteService {

    private final Revisions revisions;
    private final Schemas schemas;
    private final RelationshipStore store;
    private final Map<Operation, Counter> changed = new EnumMap<>(Operation.class);

    WriteService(Revisions revisions, Schemas schemas, RelationshipStore store, MeterRegistry metrics) {
        for (Operation operation : Operation.values()) {
            changed.put(
                    operation,
                    Counter.builder("wayleave.changes")
                            .description("Changes of relationships that clients asked for")
                            .tag("operation", operation.name())
                            .register(metrics));
        }
        this.revisions = revisions;
        this.schemas = schemas;
        this.store = store;
    }

    /**
     * Applies the changes and returns the revision at which they are visible.
     *
     * @param actor the ID of the key, for the audit log
     */
    @Transactional
    public long write(long tenant, String actor, List<Precondition> preconditions, List<Change> changes) {
        Set<Relationship> seen = new HashSet<>();
        for (Change change : changes) {
            if (!seen.add(change.relationship())) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST, "duplicate_change", change.relationship() + " is changed twice.");
            }
        }
        long revision = revisions.next(tenant, actor);
        Schema schema = schemas.at(tenant, revision);
        // Also for what is deleted or expected: a name that the schema does not know is a mistake and not a "no".
        Stream.concat(
                        preconditions.stream().map(Precondition::relationship),
                        changes.stream().map(Change::relationship))
                .forEach(one -> schema.problemWith(one).ifPresent(problem -> {
                    throw new ApiException(
                            HttpStatus.UNPROCESSABLE_CONTENT, "does_not_fit_schema", one + ": " + problem);
                }));
        // One moment for the whole write. With several, one precondition could hold before an end and another after it.
        Instant now = store.now();
        for (Precondition precondition : preconditions) {
            if (store.exists(tenant, precondition.relationship(), now) != precondition.exists()) {
                throw new ApiException(
                        HttpStatus.CONFLICT,
                        "precondition_failed",
                        "%s %s."
                                .formatted(
                                        precondition.relationship(),
                                        precondition.exists() ? "does not exist" : "exists"));
            }
        }
        for (Change change : changes) {
            if (change.expiresAt() != null && !change.expiresAt().isAfter(now)) {
                throw new ApiException(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "expires_in_the_past",
                        change.relationship() + " would have expired already.");
            }
        }
        int position = 0;
        for (Change change : changes) {
            Relationship one = change.relationship();
            if (change.operation() == Operation.DELETE) {
                store.delete(tenant, one, revision);
                continue;
            }
            Cursor place = new Cursor(revision, ++position);
            boolean touch = change.operation() == Operation.TOUCH;
            // Most are new, so that is tried first.
            boolean added = store.add(tenant, one, change.expiresAt(), place)
                    || (store.replace(tenant, one, change.expiresAt(), touch, revision, now)
                            && store.add(tenant, one, change.expiresAt(), place));
            if (!added && !touch) {
                throw new ApiException(HttpStatus.CONFLICT, "relationship_exists", one + " exists already.");
            }
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                changes.forEach(change -> changed.get(change.operation()).increment());
            }
        });
        return revision;
    }
}
