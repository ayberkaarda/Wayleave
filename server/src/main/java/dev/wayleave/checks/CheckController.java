package dev.wayleave.checks;

import dev.wayleave.domain.Explanation;
import dev.wayleave.domain.ObjectRef;
import dev.wayleave.domain.Place;
import dev.wayleave.domain.Schema;
import dev.wayleave.domain.Subject;
import dev.wayleave.domain.SubjectSet;
import dev.wayleave.domain.SubjectTree;
import dev.wayleave.schemas.Schemas;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.ConsistencyToken;
import dev.wayleave.tenants.State;
import dev.wayleave.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CheckController {

    private static final String NAME = "[a-z][a-z0-9_]{0,63}";

    /** {@code permission} can also be a relation. Without {@code consistency} the answer is about the latest state. */
    record CheckRequest(
            @NotNull ObjectRef resource,
            @NotNull @Pattern(regexp = NAME) String permission,
            @NotNull Subject subject,
            @Valid @Nullable Consistency consistency) {}

    /** {@code revision} and {@code token} name the state that the answer is about. */
    record CheckResponse(boolean allowed, long revision, String token, Explanation explanation) {}

    record ExpandRequest(
            @NotNull ObjectRef resource,
            @NotNull @Pattern(regexp = NAME) String permission,
            @Valid @Nullable Consistency consistency) {}

    record ExpandResponse(long revision, String token, SubjectTree tree) {}

    private final Snapshots snapshots;
    private final Schemas schemas;
    private final Evaluation evaluation;

    CheckController(Snapshots snapshots, Schemas schemas, Evaluation evaluation) {
        this.snapshots = snapshots;
        this.schemas = schemas;
        this.evaluation = evaluation;
    }

    /** Whether the subject has the permission on the resource, and why. */
    @PostMapping("/v1/check")
    CheckResponse check(@AuthenticationPrincipal Caller caller, @Valid @RequestBody CheckRequest request) {
        State state = state(caller, request.consistency());
        Schema schema = schemas.atCommitted(caller.tenant(), state.revision());
        SubjectSet resource = new SubjectSet(request.resource(), request.permission());
        refuse("not_in_schema", schema.problemWith(resource).or(() -> schema.problemWith(request.subject())));
        refuse(
                "single_subject_needed",
                schema.cannotAnswer(new Place(resource.object().type(), resource.relation()), request.subject()));
        Explanation explanation = evaluation.check(caller.tenant(), state, resource, request.subject());
        return new CheckResponse(
                explanation.allowed(),
                state.revision(),
                ConsistencyToken.of(caller.tenant(), state.revision()),
                explanation);
    }

    /** Everybody who has the permission on the resource, and through what. */
    @PostMapping("/v1/expand")
    ExpandResponse expand(@AuthenticationPrincipal Caller caller, @Valid @RequestBody ExpandRequest request) {
        State state = state(caller, request.consistency());
        SubjectSet resource = new SubjectSet(request.resource(), request.permission());
        refuse(
                "not_in_schema",
                schemas.atCommitted(caller.tenant(), state.revision()).problemWith(resource));
        return new ExpandResponse(
                state.revision(),
                ConsistencyToken.of(caller.tenant(), state.revision()),
                evaluation.expand(caller.tenant(), state, resource));
    }

    private State state(Caller caller, @Nullable Consistency consistency) {
        return snapshots.choose(caller, consistency == null ? Consistency.DEFAULT : consistency);
    }

    private static void refuse(String code, Optional<String> problem) {
        if (problem.isPresent()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, code, problem.get());
        }
    }
}
