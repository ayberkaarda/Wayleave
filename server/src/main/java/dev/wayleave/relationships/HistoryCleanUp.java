package dev.wayleave.relationships;

import dev.wayleave.web.SqlStates;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.function.IntConsumer;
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
    private final Counter deleted;

    HistoryCleanUp(JdbcClient jdbc, HistoryProperties properties, MeterRegistry metrics) {
        this.deleted = Counter.builder("wayleave.history.deleted")
                .description("Relationships that no readable state contained any more")
                .register(metrics);
        this.jdbc = jdbc;
        this.properties = properties;
    }

    @Scheduled(
            fixedDelayString = "${wayleave.history.clean-up-interval}",
            initialDelayString = "${wayleave.history.clean-up-interval}")
    void scheduled() {
        try {
            int count = run(properties.retention());
            if (count > 0) {
                LOG.info("Deleted {} relationships that no readable state contains", count);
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
        for (long tenant : jdbc.sql("select id from tenant").query(Long.class).list()) {
            try {
                while (moveHorizon(tenant, retention)) {
                    // There is more to forget than one step looks at.
                }
            } catch (DataAccessException e) {
                if (!SqlStates.LOCK_TIMEOUT.equals(SqlStates.of(e))) {
                    throw e;
                }
                // Somebody holds this tenant. The others need not wait for that.
                LOG.warn("Could not move the horizon of tenant {}, will try again: {}", tenant, e.getMessage());
            }
        }
        int relationships = inBatches(deleted::increment, """
                delete from relationship where ctid = any (array(
                    select r.ctid from horizon h
                      join relationship r on r.tenant_id = h.tenant_id and r.deleted_revision <= h.oldest_revision
                       and r.deleted_revision <> 9223372036854775807
                     limit :batch for update of r skip locked))
                """);
        inBatches(count -> {}, """
                delete from revision where ctid = any (array(
                    select v.ctid from horizon h
                      join revision v on v.tenant_id = h.tenant_id and v.revision < h.oldest_revision
                     limit :batch))
                """);
        return relationships;
    }

    /** Looks only at the oldest revisions, so the time does not depend on how many must be kept. */
    private boolean moveHorizon(long tenant, Duration retention) {
        return jdbc.sql("""
                        insert into horizon (tenant_id, oldest_revision)
                        select :tenant, max(v.revision) from (
                            select revision, created_at from revision
                             where tenant_id = :tenant and revision >= coalesce(
                                   (select oldest_revision from horizon where tenant_id = :tenant), 0)
                             order by revision limit :batch) v
                         where v.created_at <= clock_timestamp() - cast(:seconds as double precision) * interval '1 second'
                        having max(v.revision) is not null
                        on conflict (tenant_id) do update set oldest_revision = excluded.oldest_revision
                         where horizon.oldest_revision < excluded.oldest_revision
                        """)
                        .param("tenant", tenant)
                        .param("batch", BATCH)
                        .param("seconds", retention.toMillis() / 1000.0)
                        .update()
                == 1;
    }

    /** Small transactions, so nobody waits for long and an interrupted run has not worked in vain. */
    private int inBatches(IntConsumer after, String delete) {
        int all = 0;
        int count;
        do {
            count = jdbc.sql(delete).param("batch", BATCH).update();
            after.accept(count);
            all += count;
        } while (count == BATCH);
        return all;
    }
}
