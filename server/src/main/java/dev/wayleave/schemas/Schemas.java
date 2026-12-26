package dev.wayleave.schemas;

import dev.wayleave.domain.Schema;
import dev.wayleave.domain.SchemaParser;
import dev.wayleave.web.ApiException;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The versions of the schema of each tenant. */
@Repository
public class Schemas {

    private final JdbcClient jdbc;

    Schemas(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The schema in force at a revision. */
    public Schema at(long tenant, long revision) {
        return find(tenant, revision)
                .map(version -> SchemaParser.parse(version.source()))
                .orElseThrow(() -> new ApiException(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "no_schema",
                        "The tenant has no schema yet. Write one first."));
    }

    Optional<SchemaVersion> find(long tenant, long revision) {
        return jdbc.sql("""
                        select version, source, created_revision, created_at from schema_version
                         where tenant_id = :tenant and created_revision <= :revision
                         order by version desc limit 1
                        """)
                .param("tenant", tenant)
                .param("revision", revision)
                .query((rs, row) -> new SchemaVersion(
                        rs.getInt("version"),
                        rs.getString("source"),
                        rs.getLong("created_revision"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .optional();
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
