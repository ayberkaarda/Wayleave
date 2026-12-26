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

    /** The last committed revision. */
    public long current(long tenant) {
        return jdbc.sql("select revision from tenant where id = :tenant")
                .param("tenant", tenant)
                .query(Long.class)
                .single();
    }

    /**
     * Takes the next revision and holds back all other writers of the tenant until the transaction ends, so revisions
     * become visible in their order. Must come before anything else that the write reads.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long next(long tenant) {
        return jdbc.sql("update tenant set revision = revision + 1 where id = :tenant returning revision")
                .param("tenant", tenant)
                .query(Long.class)
                .single();
    }
}
