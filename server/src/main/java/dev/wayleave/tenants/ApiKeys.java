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

    /** Who the secret belongs to, unless it is unknown or revoked. */
    Optional<Caller> caller(String secret) {
        return jdbc.sql("select tenant_id, id, role from api_key where hash = :hash and revoked_at is null")
                .param("hash", NewKey.hash(secret))
                .query((rs, row) ->
                        new Caller(rs.getLong("tenant_id"), rs.getString("id"), Role.valueOf(rs.getString("role"))))
                .optional();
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

    /** Makes changes of the keys of a tenant wait for each other until the transaction ends. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(long tenant) {
        jdbc.sql("select id from tenant where id = :tenant for update")
                .param("tenant", tenant)
                .query(Long.class)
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
