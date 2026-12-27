package dev.wayleave.schemas;

import dev.wayleave.domain.Schema;
import dev.wayleave.domain.SchemaParser;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.Revisions;
import dev.wayleave.tenants.State;
import dev.wayleave.web.ApiException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SchemaService {

    private static final int SHOWN = 5;

    /** Each one names all that the relation accepts, which can be most of the schema. */
    private static final int SHOWN_IN_PREVIEW = 100;

    private final Schemas schemas;
    private final Revisions revisions;
    private final StoredShapes stored;

    SchemaService(Schemas schemas, Revisions revisions, StoredShapes stored) {
        this.schemas = schemas;
        this.revisions = revisions;
        this.stored = stored;
    }

    List<SchemaVersion> before(long tenant, int version, int limit) {
        return schemas.before(tenant, version, limit);
    }

    SchemaVersion current(Caller caller) {
        return schemas.find(caller.tenant(), caller.latest().state().revision())
                .orElseThrow(() -> ApiException.notFound("schema", "yet"));
    }

    /**
     * What a preview compares with, all of it from one moment.
     *
     * @param current the version in force, or empty if there is none yet
     * @param misfits up to 100 examples of relationships that the new schema does not accept
     */
    public record Basis(State state, Optional<SchemaVersion> current, List<String> misfits) {}

    /** In one snapshot of the database, so the misfits are about exactly this state. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Basis basis(long tenant, Schema schema) {
        State state = revisions.latest(tenant).state();
        return new Basis(
                state,
                schemas.find(tenant, state.revision()),
                misfits(tenant, state.expired(), schema, SHOWN_IN_PREVIEW));
    }

    private List<String> misfits(long tenant, Instant expired, Schema schema, int most) {
        return stored.examples(tenant, expired).stream()
                .flatMap(example -> schema.problemWith(example).stream().map(problem -> example + ": " + problem))
                .limit(most)
                .toList();
    }

    /**
     * Puts a new version in force, unless relationships exist that it would not accept.
     *
     * @param expected the version that it was made for, 0 for none, or null to replace whatever is there
     */
    @Transactional
    public SchemaVersion replace(Caller caller, String source, @Nullable Integer expected) {
        Schema schema = SchemaParser.parse(source);
        long revision = revisions.next(caller.tenant(), caller.keyId());
        int before = schemas.find(caller.tenant(), revision)
                .map(SchemaVersion::version)
                .orElse(0);
        if (expected != null && expected != before) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "schema_changed",
                    "Version %d is in force and not version %d.".formatted(before, expected));
        }
        // Nobody should have to delete what has expired and is only waiting to be marked.
        Instant expired = revisions.latest(caller.tenant()).state().expired();
        List<String> misfits = misfits(caller.tenant(), expired, schema, SHOWN);
        if (!misfits.isEmpty()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "schema_in_use",
                    "Delete the relationships that the new schema does not accept first. For example "
                            + String.join(" ", misfits));
        }
        schemas.add(caller.tenant(), before + 1, source, revision, caller.keyId());
        return schemas.find(caller.tenant(), revision).orElseThrow();
    }
}
