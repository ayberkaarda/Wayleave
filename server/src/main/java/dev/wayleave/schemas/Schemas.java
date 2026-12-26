package dev.wayleave.schemas;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import dev.wayleave.domain.Schema;
import dev.wayleave.domain.SchemaParser;
import dev.wayleave.web.ApiException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The versions of the schema of each tenant. */
@Repository
public class Schemas {

    /** Characters of schema text whose parsed form is kept. */
    private static final long MAX_KEPT = 10_000_000;

    private record State(long tenant, long revision) {}

    private record Parsed(Schema schema, int length) {}

    private final Cache<String, Schema> bySource = Caffeine.newBuilder()
            .maximumWeight(MAX_KEPT)
            .weigher((String source, Schema schema) -> 100 + source.length())
            .build();
    private final Cache<State, Parsed> byState = Caffeine.newBuilder()
            .maximumWeight(MAX_KEPT)
            .weigher((State state, Parsed parsed) -> 100 + parsed.length())
            .build();
    private final JdbcClient jdbc;

    Schemas(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The schema in force at a revision that is committed. A committed state never changes, so this can be kept. */
    public Schema atCommitted(long tenant, long revision) {
        State state = new State(tenant, revision);
        Parsed kept = byState.getIfPresent(state);
        if (kept == null) {
            kept = parsed(tenant, revision);
            byState.put(state, kept);
        }
        return kept.schema();
    }

    /**
     * The schema in force at the revision that this transaction is taking. If it fails, the same number will name
     * another state.
     */
    public Schema at(long tenant, long revision) {
        return parsed(tenant, revision).schema();
    }

    private Parsed parsed(long tenant, long revision) {
        return find(tenant, revision)
                .map(version -> new Parsed(
                        bySource.get(version.source(), SchemaParser::parse),
                        version.source().length()))
                .orElseThrow(() -> new ApiException(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "no_schema",
                        "The tenant has no schema yet. Write one first."));
    }

    Optional<SchemaVersion> find(long tenant, long revision) {
        return jdbc.sql("""
                        select version, source, created_revision, created_at, created_by from schema_version
                         where tenant_id = :tenant and created_revision <= :revision
                         order by version desc limit 1
                        """)
                .param("tenant", tenant)
                .param("revision", revision)
                .query((rs, row) -> version(rs))
                .optional();
    }

    /** The newest versions before one, newest first. */
    List<SchemaVersion> before(long tenant, int version, int limit) {
        return jdbc.sql("""
                        select version, source, created_revision, created_at, created_by from schema_version
                         where tenant_id = :tenant and version < :version order by version desc limit :limit
                        """)
                .param("tenant", tenant)
                .param("version", version)
                .param("limit", limit)
                .query((rs, row) -> version(rs))
                .list();
    }

    private static SchemaVersion version(ResultSet rs) throws SQLException {
        return new SchemaVersion(
                rs.getInt("version"),
                rs.getString("source"),
                rs.getLong("created_revision"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getString("created_by"));
    }

    /** Versions by the revision that put them in force, for the writes after {@code after} up to {@code last}. */
    public Map<Long, Integer> versions(long tenant, long after, long last) {
        Map<Long, Integer> versions = new HashMap<>();
        jdbc.sql("""
                        select created_revision, version from schema_version
                         where tenant_id = :tenant and created_revision > :after and created_revision <= :last
                        """)
                .param("tenant", tenant)
                .param("after", after)
                .param("last", last)
                .query(rs -> {
                    versions.put(rs.getLong("created_revision"), rs.getInt("version"));
                });
        return versions;
    }

    void add(long tenant, int version, String source, long revision, String keyId) {
        jdbc.sql("""
                        insert into schema_version (tenant_id, version, source, created_revision, created_by)
                        values (:tenant, :version, :source, :revision, :key)
                        """)
                .param("tenant", tenant)
                .param("version", version)
                .param("source", source)
                .param("revision", revision)
                .param("key", keyId)
                .update();
    }
}
