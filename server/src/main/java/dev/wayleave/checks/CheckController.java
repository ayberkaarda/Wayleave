package dev.wayleave.checks;

import dev.wayleave.domain.Check;
import dev.wayleave.domain.ObjectRef;
import dev.wayleave.domain.Relationship;
import dev.wayleave.domain.Schema;
import dev.wayleave.domain.Subject;
import dev.wayleave.domain.SubjectSet;
import dev.wayleave.relationships.RelationshipStore;
import dev.wayleave.schemas.Schemas;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.Revisions;
import dev.wayleave.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CheckController {

    record CheckRequest(
            @NotNull ObjectRef resource,

            @NotNull @Pattern(regexp = "[a-z][a-z0-9_]{0,63}")
            String relation,

            @NotNull Subject subject) {}

    /**
     * The answer.
     *
     * @param revision the state that the answer is about
     * @param path the relationships that grant access, from the resource to the subject
     */
    record CheckResponse(boolean allowed, long revision, List<Relationship> path) {}

    private final Revisions revisions;
    private final Schemas schemas;
    private final RelationshipStore store;
    private final CheckProperties properties;

    CheckController(Revisions revisions, Schemas schemas, RelationshipStore store, CheckProperties properties) {
        this.revisions = revisions;
        this.schemas = schemas;
        this.store = store;
        this.properties = properties;
    }

    /** Whether the subject has the relation to the resource now, and through which relationships. */
    @PostMapping("/v1/check")
    CheckResponse check(@AuthenticationPrincipal Caller caller, @Valid @RequestBody CheckRequest request) {
        long revision = revisions.current(caller.tenant());
        Schema schema = schemas.at(caller.tenant(), revision);
        SubjectSet resource = new SubjectSet(request.resource(), request.relation());
        Optional<String> problem = schema.problemWith(resource).or(() -> schema.problemWith(request.subject()));
        if (problem.isPresent()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "not_in_schema", problem.get());
        }
        Check.Result result =
                new Check(store.at(caller.tenant(), revision), properties.limits()).check(resource, request.subject());
        return new CheckResponse(result.allowed(), revision, result.path());
    }
}
