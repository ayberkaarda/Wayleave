package dev.wayleave.schemas;

import dev.wayleave.domain.Schema;
import dev.wayleave.domain.SchemaParser;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.Revisions;
import dev.wayleave.web.ApiException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class SchemaService {

    private static final int SHOWN = 5;

    private final Schemas schemas;
    private final Revisions revisions;
    private final StoredShapes stored;

    SchemaService(Schemas schemas, Revisions revisions, StoredShapes stored) {
        this.schemas = schemas;
        this.revisions = revisions;
        this.stored = stored;
    }

    SchemaVersion current(Caller caller) {
        return schemas.find(caller.tenant(), caller.latest().state().revision())
                .orElseThrow(() -> ApiException.notFound("schema", "yet"));
    }

    /** Puts a new version in force, unless relationships exist that it would not accept. */
    @Transactional
    public SchemaVersion replace(Caller caller, String source) {
        Schema schema = SchemaParser.parse(source);
        long revision = revisions.next(caller.tenant());
        // Nobody should have to delete what has expired and is only waiting to be marked.
        stored.dropExpired(caller.tenant(), revision);
        List<String> misfits = stored.examples(caller.tenant()).stream()
                .flatMap(example -> schema.problemWith(example).stream().map(problem -> example + ": " + problem))
                .limit(SHOWN)
                .toList();
        if (!misfits.isEmpty()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "schema_in_use",
                    "Delete the relationships that the new schema does not accept first. For example "
                            + String.join(" ", misfits));
        }
        int version = schemas.find(caller.tenant(), revision)
                        .map(SchemaVersion::version)
                        .orElse(0)
                + 1;
        schemas.add(caller.tenant(), version, source, revision, caller.keyId());
        return schemas.find(caller.tenant(), revision).orElseThrow();
    }
}
