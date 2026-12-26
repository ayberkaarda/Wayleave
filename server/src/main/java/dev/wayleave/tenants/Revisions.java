package dev.wayleave.tenants;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Numbers the states of a tenant. */
@Repository
public class Revisions {

    /** Columns of the current state of the tenant {@code t}. The clock of the database counts, there is only one. */
    static final String STATE = """
             t.revision, coalesce((select max(r.expires_at) from relationship r
                                    where r.tenant_id = t.id and r.deleted_revision = 9223372036854775807
                                      and r.expires_at <> 'infinity' and r.expires_at <= statement_timestamp()),
                                  'epoch') as expired
            """;

    /** The service itself, when it deletes what has expired. */
    public static final String EXPIRY = "expiry";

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

    static State state(ResultSet rs) throws SQLException {
        return new State(
                rs.getLong("revision"),
                rs.getObject("expired", OffsetDateTime.class).toInstant());
    }

    /** A write and when it had its turn. */
    public record Taken(long revision, Instant at) {}

    /** The writes after a revision, oldest first. */
    public List<Taken> after(long tenant, long revision, int most) {
        return jdbc.sql("""
                        select revision, created_at from revision
                         where tenant_id = :tenant and revision > :revision order by revision limit :most
                        """)
                .param("tenant", tenant)
                .param("revision", revision)
                .param("most", most)
                .query((rs, row) -> new Taken(
                        rs.getLong("revision"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    /** The last committed state, read now. */
    public Caller.Latest latest(long tenant) {
        long readAt = System.nanoTime();
        return new Caller.Latest(
                jdbc.sql("select" + STATE + "from tenant t where t.id = :tenant")
                        .param("tenant", tenant)
                        .query((rs, row) -> state(rs))
                        .single(),
                readAt);
    }

    /**
     * Takes the next revision and holds back all other writers of the tenant until the transaction ends, so revisions
     * become visible in their order. Must come before anything else that the write reads.
     *
     * @param actor who writes, for the audit log: the ID of a key or {@link #EXPIRY}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long next(long tenant, String actor) {
        long revision = jdbc.sql("""
                        update tenant set revision = revision + 1 where id = :tenant
                        returning revision, set_config('wayleave.actor', :actor, true)
                        """)
                .param("tenant", tenant)
                .param("actor", actor)
                .query((rs, row) -> rs.getLong("revision"))
                .single();
        jdbc.sql("insert into revision (tenant_id, revision) values (:tenant, :revision)")
                .param("tenant", tenant)
                .param("revision", revision)
                .update();
        return revision;
    }
}
