package dev.wayleave.relationships;

import dev.wayleave.tenants.Revisions;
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

    Expiry(RelationshipStore store, Revisions revisions, TransactionTemplate transaction) {
        this.store = store;
        this.revisions = revisions;
        this.transaction = transaction;
    }

    @Scheduled(
            fixedDelayString = "${wayleave.history.expiry-interval}",
            initialDelayString = "${wayleave.history.expiry-interval}")
    void scheduled() {
        try {
            run();
        } catch (DataAccessException | CannotCreateTransactionException e) {
            LOG.warn("Could not delete expired relationships, will try again: {}", e.getMessage());
        }
    }

    /** Deletes everything that has expired, in writes that hold back others only for a moment. */
    public void run() {
        for (long tenant : store.withExpired()) {
            while (batch(tenant) == BATCH) {
                // There is more.
            }
        }
    }

    private int batch(long tenant) {
        Integer deleted = transaction.execute(status -> {
            int count = store.dropExpired(tenant, revisions.next(tenant), BATCH);
            if (count == 0) {
                // Another instance was faster. No revision without a change.
                status.setRollbackOnly();
            }
            return count;
        });
        return deleted == null ? 0 : deleted;
    }
}
