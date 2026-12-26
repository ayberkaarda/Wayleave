package dev.wayleave.audit;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads the audit log. Only triggers of the database write it (docs/adr/0014). */
@Repository
class AuditLog {

    enum Action {
        RELATIONSHIP_CREATED,
        RELATIONSHIP_DELETED,
        /** It reached its end. */
        RELATIONSHIP_EXPIRED,
        SCHEMA_ACTIVATED,
        KEY_CREATED,
        KEY_REVOKED
    }

    /**
     * One change.
     *
     * @param actor the ID of the key, {@code expiry} for the end of a relationship or {@code operator} for the first key
     * @param actorName the name of the key
     * @param revision the write that it was a part of. Keys are not a part of a state.
     * @param relationship what was created or deleted
     * @param detail the version of a schema, or the ID and the role of a key
     */
    record Entry(
            UUID id,
            Instant at,
            String actor,
            @Nullable String actorName,
            Action action,
            @Nullable Long revision,
            @Nullable String relationship,
            @Nullable Instant expiresAt,
            @Nullable String detail) {}

    /** What is null matches everything. */
    record Filter(
            @Nullable String resource,
            @Nullable String subject,
            @Nullable String actor,
            @Nullable Action action) {}

    private final JdbcClient jdbc;

    AuditLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Newest first. */
    List<Entry> before(long tenant, Filter filter, @Nullable UUID cursor, int limit) {
        // Only the conditions that are needed, so that each can use its index.
        StringBuilder where = new StringBuilder();
        Map<String, Object> values = new LinkedHashMap<>();
        add(where, values, " and a.resource = :resource", "resource", filter.resource());
        add(where, values, " and a.subject = :subject", "subject", filter.subject());
        add(where, values, " and a.actor = :actor", "actor", filter.actor());
        add(where, values, " and a.id < :cursor", "cursor", cursor);
        if (filter.action() != null) {
            // The name of a constant and not a parameter, or the index for rare actions could not be used.
            where.append(" and a.action = '").append(filter.action().name()).append('\'');
        }
        return jdbc.sql("""
                        select a.id, a.at, a.actor, k.name, a.action, a.revision, a.resource, a.relation, a.subject,
                               a.expires_at, a.detail
                          from audit_log a left join api_key k on k.tenant_id = a.tenant_id and k.id = a.actor
                         where a.tenant_id = :tenant""" + where + " order by a.id desc limit :limit")
                .param("tenant", tenant)
                .param("limit", limit)
                .params(values)
                .query((rs, row) -> new Entry(
                        rs.getObject("id", UUID.class),
                        rs.getObject("at", OffsetDateTime.class).toInstant(),
                        rs.getString("actor"),
                        rs.getString("name"),
                        Action.valueOf(rs.getString("action")),
                        rs.getObject("revision", Long.class),
                        rs.getString("resource") == null
                                ? null
                                : rs.getString("resource") + "#" + rs.getString("relation") + "@"
                                        + rs.getString("subject"),
                        instant(rs.getObject("expires_at", OffsetDateTime.class)),
                        rs.getString("detail")))
                .list();
    }

    private static @Nullable Instant instant(@Nullable OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }

    private static void add(
            StringBuilder where, Map<String, Object> values, String condition, String name, @Nullable Object value) {
        if (value != null) {
            where.append(condition);
            values.put(name, value);
        }
    }
}
