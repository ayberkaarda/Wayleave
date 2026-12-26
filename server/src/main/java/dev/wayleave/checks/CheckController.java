package dev.wayleave.checks;

import dev.wayleave.domain.Check;
import dev.wayleave.domain.Expand;
import dev.wayleave.domain.Explanation;
import dev.wayleave.domain.ObjectRef;
import dev.wayleave.domain.Relationships;
import dev.wayleave.domain.Schema;
import dev.wayleave.domain.Subject;
import dev.wayleave.domain.SubjectSet;
import dev.wayleave.domain.SubjectTree;
import dev.wayleave.relationships.RelationshipStore;
import dev.wayleave.schemas.Schemas;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.Revisions;
import dev.wayleave.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CheckController {

    private static final String NAME = "[a-z][a-z0-9_]{0,63}";

    /** {@code permission} can also be a relation. */
    record CheckRequest(
            @NotNull ObjectRef resource,
            @NotNull @Pattern(regexp = NAME) String permission,
            @NotNull Subject subject) {}

    /** {@code revision} is the state that the answer is about. */
    record CheckResponse(boolean allowed, long revision, Explanation explanation) {}

    record ExpandRequest(
            @NotNull ObjectRef resource,
            @NotNull @Pattern(regexp = NAME) String permission) {}

    record ExpandResponse(long revision, SubjectTree tree) {}

    /** What one question reads: one state and the schema that was in force. */
    private record State(long revision, Schema schema, Relationships relationships) {}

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

    /** Whether the subject has the permission on the resource now, and why. */
    @PostMapping("/v1/check")
    CheckResponse check(@AuthenticationPrincipal Caller caller, @Valid @RequestBody CheckRequest request) {
        State state = now(caller);
        SubjectSet resource = new SubjectSet(request.resource(), request.permission());
        refuse(state.schema().problemWith(resource).or(() -> state.schema().problemWith(request.subject())));
        state.schema().cannotAnswer(resource, request.subject()).ifPresent(problem -> {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "single_subject_needed", problem);
        });
        Explanation explanation = new Check(state.schema(), state.relationships(), properties.limits())
                .check(resource, request.subject());
        return new CheckResponse(explanation.allowed(), state.revision(), explanation);
    }

    /** Everybody who has the permission on the resource now, and through what. */
    @PostMapping("/v1/expand")
    ExpandResponse expand(@AuthenticationPrincipal Caller caller, @Valid @RequestBody ExpandRequest request) {
        State state = now(caller);
        SubjectSet resource = new SubjectSet(request.resource(), request.permission());
        refuse(state.schema().problemWith(resource));
        return new ExpandResponse(
                state.revision(), Expand.expand(state.schema(), state.relationships(), properties.limits(), resource));
    }

    private State now(Caller caller) {
        long revision = revisions.current(caller.tenant());
        return new State(revision, schemas.at(caller.tenant(), revision), store.at(caller.tenant(), revision));
    }

    private static void refuse(Optional<String> problem) {
        if (problem.isPresent()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "not_in_schema", problem.get());
        }
    }
}
