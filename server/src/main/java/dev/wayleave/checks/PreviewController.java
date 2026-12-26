package dev.wayleave.checks;

import dev.wayleave.domain.Explanation;
import dev.wayleave.domain.LimitExceededException;
import dev.wayleave.domain.ObjectRef;
import dev.wayleave.domain.Place;
import dev.wayleave.domain.Schema;
import dev.wayleave.domain.SchemaParser;
import dev.wayleave.domain.Subject;
import dev.wayleave.domain.SubjectSet;
import dev.wayleave.schemas.SchemaService;
import dev.wayleave.schemas.SchemaService.Basis;
import dev.wayleave.schemas.SchemaVersion;
import dev.wayleave.schemas.Schemas;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.ConsistencyToken;
import dev.wayleave.tenants.State;
import dev.wayleave.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Shows what a new schema would change before it is in force (docs/adr/0013). */
@RestController
class PreviewController {

    private static final int MAX_CHECKS = 50;
    private static final long MAX_TIME = Duration.ofSeconds(10).toNanos();

    record Sample(
            @NotNull ObjectRef resource,
            @NotNull @Pattern(regexp = Checks.NAME) String permission,
            @NotNull Subject subject) {}

    record PreviewRequest(
            @NotNull String source,
            @Nullable @Size(max = MAX_CHECKS) List<@NotNull @Valid Sample> checks) {}

    enum Answer {
        ALLOWED,
        DENIED,
        /** The question makes no sense in this schema or is too large. An application would get an error. */
        ERROR
    }

    /**
     * An answer.
     *
     * @param problem what is wrong with the question, only for {@code ERROR}
     * @param explanation why, only if the two answers differ
     */
    record Outcome(
            Answer answer,
            @Nullable String problem,
            @Nullable Explanation explanation) {}

    record Compared(
            ObjectRef resource, String permission, Subject subject, boolean changed, Outcome before, Outcome after) {}

    /**
     * What would change.
     *
     * @param version the version in force that the new one was compared with, or 0
     * @param token names the state that all answers are about
     * @param misfits relationships that the new schema does not accept, one example of each kind. While there are any, it
     *     cannot be put in force and {@code checks} is empty.
     */
    record Preview(int version, String token, List<String> misfits, List<Compared> checks, int changed) {}

    private final SchemaService versions;
    private final Schemas schemas;
    private final Evaluation evaluation;

    PreviewController(SchemaService versions, Schemas schemas, Evaluation evaluation) {
        this.versions = versions;
        this.schemas = schemas;
        this.evaluation = evaluation;
    }

    /** Compares the answers of the schema in force with those of a new one. Changes nothing. */
    @PostMapping("/v1/schema/preview")
    Preview preview(@AuthenticationPrincipal Caller caller, @Valid @RequestBody PreviewRequest request) {
        Schema after = SchemaParser.parse(request.source());
        long tenant = caller.tenant();
        Basis basis = versions.basis(tenant, after);
        State state = basis.state();
        List<Compared> compared = new ArrayList<>();
        if (basis.misfits().isEmpty() && request.checks() != null) {
            Optional<Schema> before = basis.current().map(version -> schemas.atCommitted(tenant, state.revision()));
            long begin = System.nanoTime();
            for (Sample sample : request.checks()) {
                if (System.nanoTime() - begin > MAX_TIME) {
                    throw new ApiException(
                            HttpStatus.UNPROCESSABLE_CONTENT,
                            "limit_exceeded",
                            "This takes too long. Send fewer checks.");
                }
                SubjectSet set = new SubjectSet(sample.resource(), sample.permission());
                compared.add(compare(
                        sample,
                        before.map(schema -> outcome(
                                        schema,
                                        set,
                                        sample.subject(),
                                        () -> evaluation.check(tenant, state, set, sample.subject())))
                                .orElseGet(() -> error("There is no schema yet.")),
                        outcome(
                                after,
                                set,
                                sample.subject(),
                                () -> evaluation.checkWith(after, tenant, state, set, sample.subject()))));
            }
        }
        return new Preview(
                basis.current().map(SchemaVersion::version).orElse(0),
                ConsistencyToken.of(tenant, state),
                basis.misfits(),
                compared,
                (int) compared.stream().filter(Compared::changed).count());
    }

    private static Compared compare(Sample sample, Outcome before, Outcome after) {
        boolean changed = before.answer() != after.answer();
        return new Compared(
                sample.resource(),
                sample.permission(),
                sample.subject(),
                changed,
                changed ? before : new Outcome(before.answer(), before.problem(), null),
                changed ? after : new Outcome(after.answer(), after.problem(), null));
    }

    private static Outcome outcome(Schema schema, SubjectSet set, Subject subject, Supplier<Explanation> check) {
        Optional<String> problem = schema.problemWith(set)
                .or(() -> schema.problemWith(subject))
                .or(() -> schema.cannotAnswer(new Place(set.object().type(), set.relation()), subject));
        if (problem.isPresent()) {
            return error(problem.get());
        }
        try {
            Explanation explanation = check.get();
            return new Outcome(explanation.allowed() ? Answer.ALLOWED : Answer.DENIED, null, explanation);
        } catch (LimitExceededException e) {
            return error(String.valueOf(e.getMessage()));
        }
    }

    private static Outcome error(String problem) {
        return new Outcome(Answer.ERROR, problem, null);
    }
}
