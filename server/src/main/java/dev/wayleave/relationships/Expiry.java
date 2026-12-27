package dev.wayleave.relationships;

import dev.wayleave.tenants.Revisions;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Turns the end of a relationship into a deletion like any other, with a revision of its own. No check waits for this: an
 * expired relationship grants nothing from its last moment on.
 */
@Component
public class Expiry {

    private static final Logger LOG = LoggerFactory.getLogger(Expiry.class);
    private static final int BATCH = 1_000;

    private final RelationshipStore store;
    private final Revisions revisions;
    private final TransactionTemplate transaction;
    private final Counter expired;

    Expiry(RelationshipStore store, Revisions revisions, TransactionTemplate transaction, MeterRegistry metrics) {
        this.expired = Counter.builder("wayleave.expired")
                .description("Relationships that the regular run deleted because they had reached their end")
                .register(metrics);
        this.store = store;
        this.revisions = revisions;
        this.transaction = transaction;
    }

    /**
     * Deletes everything that has expired, in writes that hold back others only for a moment. A tenant where this fails is
     * tried again the next time and does not keep the others waiting.
     */
    @Scheduled(
            fixedDelayString = "${wayleave.history.expiry-interval}",
            initialDelayString = "${wayleave.history.expiry-interval}")
    public void run() {
        try {
            // In turns, so a tenant with very many ends does not keep the others waiting.
            List<Long> tenants = store.withExpired();
            while (!tenants.isEmpty()) {
                tenants = tenants.stream().filter(this::hasMoreAfterBatch).toList();
            }
        } catch (DataAccessException | CannotCreateTransactionException e) {
            LOG.warn("Could not look for expired relationships, will try again: {}", e.getMessage());
        }
    }

    private boolean hasMoreAfterBatch(long tenant) {
        try {
            return batch(tenant) == BATCH;
        } catch (DataAccessException | CannotCreateTransactionException e) {
            LOG.warn("Could not delete expired relationships of tenant {}, will try again: {}", tenant, e.getMessage());
            return false;
        }
    }

    private int batch(long tenant) {
        Integer deleted = transaction.execute(status -> {
            int count = store.dropExpired(tenant, revisions.next(tenant, Revisions.EXPIRY), BATCH);
            if (count == 0) {
                // Another instance was faster. No revision without a change.
                status.setRollbackOnly();
            }
            return count;
        });
        int count = deleted == null ? 0 : deleted;
        expired.increment(count);
        return count;
    }
}
