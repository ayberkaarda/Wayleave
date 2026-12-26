package dev.wayleave.tenants;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Numbers the states of a tenant. */
@Repository
public class Revisions {

    private final JdbcClient jdbc;

    Revisions(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Whether the state can still be read completely. Rows that only older states need may already be missing, so whoever
     * reads an older state must ask after the last query and throw away what was read if the answer is no.
     */
    public boolean isReadable(long tenant, long revision) {
        return jdbc.sql(
                        "select not exists (select from horizon where tenant_id = :tenant and oldest_revision > :revision)")
                .param("tenant", tenant)
                .param("revision", revision)
                .query(Boolean.class)
                .single();
    }

    /** The last committed revision, read now. */
    public Caller.Latest latest(long tenant) {
        long readAt = System.nanoTime();
        return new Caller.Latest(
                jdbc.sql("select revision from tenant where id = :tenant")
                        .param("tenant", tenant)
                        .query(Long.class)
                        .single(),
                readAt);
    }

    /**
     * Takes the next revision and holds back all other writers of the tenant until the transaction ends, so revisions
     * become visible in their order. Must come before anything else that the write reads.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long next(long tenant) {
        long revision = jdbc.sql("update tenant set revision = revision + 1 where id = :tenant returning revision")
                .param("tenant", tenant)
                .query(Long.class)
                .single();
        jdbc.sql("insert into revision (tenant_id, revision) values (:tenant, :revision)")
                .param("tenant", tenant)
                .param("revision", revision)
                .update();
        return revision;
    }
}
