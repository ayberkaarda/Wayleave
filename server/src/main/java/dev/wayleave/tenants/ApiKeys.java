package dev.wayleave.tenants;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class ApiKeys {

    /** A key without its secret. */
    record KeyView(String id, String name, Role role, Instant createdAt) {}

    private final JdbcClient jdbc;

    ApiKeys(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Who the secret belongs to, unless it is unknown or revoked. Reads the current revision on the way. */
    public Optional<Caller> caller(String secret) {
        long readAt = System.nanoTime();
        return jdbc.sql("""
                        select k.tenant_id, k.id, k.role,""" + Revisions.STATE + """
                          from api_key k join tenant t on t.id = k.tenant_id
                         where k.hash = :hash and k.revoked_at is null
                        """)
                .param("hash", NewKey.hash(secret))
                .query((rs, row) -> new Caller(
                        rs.getLong("tenant_id"),
                        rs.getString("id"),
                        Role.valueOf(rs.getString("role")),
                        new Caller.Latest(Revisions.state(rs), readAt)))
                .optional();
    }

    /** The last committed state of the tenant, or empty if the key was revoked. */
    public Optional<State> stateFor(Caller caller) {
        return jdbc.sql("select" + Revisions.STATE + """
                          from api_key k join tenant t on t.id = k.tenant_id
                         where k.tenant_id = :tenant and k.id = :key and k.revoked_at is null
                        """)
                .param("tenant", caller.tenant())
                .param("key", caller.keyId())
                .query((rs, row) -> Revisions.state(rs))
                .optional();
    }

    MeController.Me describe(Caller caller) {
        return jdbc.sql("""
                        select t.name as tenant, k.id, k.name, k.role from api_key k join tenant t on t.id = k.tenant_id
                         where k.tenant_id = :tenant and k.id = :key
                        """)
                .param("tenant", caller.tenant())
                .param("key", caller.keyId())
                .query((rs, row) -> new MeController.Me(
                        rs.getString("tenant"),
                        rs.getString("id"),
                        rs.getString("name"),
                        Role.valueOf(rs.getString("role"))))
                .single();
    }

    void add(long tenant, NewKey key, String name, Role role) {
        jdbc.sql("insert into api_key (id, tenant_id, name, role, hash) values (:id, :tenant, :name, :role, :hash)")
                .param("id", key.id())
                .param("tenant", tenant)
                .param("name", name)
                .param("role", role.name())
                .param("hash", key.hash())
                .update();
    }

    /**
     * Makes changes of the keys of a tenant wait for each other until the transaction ends.
     *
     * @param actor who makes them, for the audit log
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(long tenant, String actor) {
        jdbc.sql("select set_config('wayleave.actor', :actor, true) from tenant where id = :tenant for update")
                .param("tenant", tenant)
                .param("actor", actor)
                .query(String.class)
                .single();
    }

    void revoke(long tenant, String id) {
        jdbc.sql("update api_key set revoked_at = now() where tenant_id = :tenant and id = :id and revoked_at is null")
                .param("tenant", tenant)
                .param("id", id)
                .update();
    }

    /** The keys that work, oldest first. */
    List<KeyView> list(long tenant) {
        return jdbc.sql("""
                        select id, name, role, created_at from api_key
                         where tenant_id = :tenant and revoked_at is null order by created_at, id
                        """)
                .param("tenant", tenant)
                .query((rs, row) -> new KeyView(
                        rs.getString("id"),
                        rs.getString("name"),
                        Role.valueOf(rs.getString("role")),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }
}
