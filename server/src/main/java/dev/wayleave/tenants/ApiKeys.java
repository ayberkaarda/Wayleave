package dev.wayleave.tenants;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ApiKeys {

    /** A key without its secret. */
    record KeyView(
            String id,
            String name,
            Role role,
            Instant createdAt,
            @Nullable Instant revokedAt) {}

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

    /** Returns false if the tenant has no such key. Revoking twice keeps the first time. */
    boolean revoke(long tenant, String id) {
        return jdbc.sql("""
                        update api_key set revoked_at = coalesce(revoked_at, now())
                         where tenant_id = :tenant and id = :id
                        """).param("tenant", tenant).param("id", id).update() == 1;
    }

    List<KeyView> list(long tenant) {
        return jdbc.sql("""
                        select id, name, role, created_at, revoked_at from api_key
                         where tenant_id = :tenant order by created_at, id
                        """)
                .param("tenant", tenant)
                .query((rs, row) -> {
                    OffsetDateTime revoked = rs.getObject("revoked_at", OffsetDateTime.class);
                    return new KeyView(
                            rs.getString("id"),
                            rs.getString("name"),
                            Role.valueOf(rs.getString("role")),
                            rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                            revoked == null ? null : revoked.toInstant());
                })
                .list();
    }
}
