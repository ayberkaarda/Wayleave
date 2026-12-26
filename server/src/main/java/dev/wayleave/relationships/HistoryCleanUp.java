package dev.wayleave.relationships;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;

/** Deletes what only states contain that nobody reads any more. Any number of instances may do this at once. */
@Component
public class HistoryCleanUp {

    private static final Logger LOG = LoggerFactory.getLogger(HistoryCleanUp.class);
    private static final int BATCH = 5_000;

    private final JdbcClient jdbc;
    private final HistoryProperties properties;

    HistoryCleanUp(JdbcClient jdbc, HistoryProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    @Scheduled(
            fixedDelayString = "${wayleave.history.clean-up-interval}",
            initialDelayString = "${wayleave.history.clean-up-interval}")
    void scheduled() {
        try {
            int deleted = run(properties.retention());
            if (deleted > 0) {
                LOG.info("Deleted {} relationships that no readable state contains", deleted);
            }
        } catch (DataAccessException | CannotCreateTransactionException e) {
            LOG.warn("Could not clean up the history, will try again: {}", e.getMessage());
        }
    }

    /**
     * Forgets all states that were replaced longer ago than {@code retention}.
     *
     * @return the number of deleted relationships
     */
    public int run(Duration retention) {
        // First the horizon and then the rows: whoever finds the horizon unchanged after reading has missed nothing.
        jdbc.sql("""
                        insert into horizon (tenant_id, oldest_revision)
                        select tenant_id, max(revision) from revision
                         where created_at <= clock_timestamp() - cast(:seconds as double precision) * interval '1 second'
                         group by tenant_id
                        on conflict (tenant_id) do update set oldest_revision = excluded.oldest_revision
                         where horizon.oldest_revision < excluded.oldest_revision
                        """).param("seconds", retention.toMillis() / 1000.0).update();
        int relationships = inBatches("""
                delete from relationship where ctid = any (array(
                    select r.ctid from horizon h
                      join relationship r on r.tenant_id = h.tenant_id and r.deleted_revision <= h.oldest_revision
                       and r.deleted_revision <> 9223372036854775807
                     limit :batch for update of r skip locked))
                """);
        inBatches("""
                delete from revision where ctid = any (array(
                    select v.ctid from horizon h
                      join revision v on v.tenant_id = h.tenant_id and v.revision < h.oldest_revision
                     limit :batch))
                """);
        return relationships;
    }

    /** Small transactions, so nobody waits for long and an interrupted run has not worked in vain. */
    private int inBatches(String delete) {
        int all = 0;
        int deleted;
        do {
            deleted = jdbc.sql(delete).param("batch", BATCH).update();
            all += deleted;
        } while (deleted == BATCH);
        return all;
    }
}
