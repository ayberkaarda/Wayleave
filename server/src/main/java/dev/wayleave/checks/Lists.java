package dev.wayleave.checks;

import dev.wayleave.domain.ObjectRef;
import dev.wayleave.domain.Place;
import dev.wayleave.domain.Schema;
import dev.wayleave.domain.Subject;
import dev.wayleave.domain.SubjectSet;
import dev.wayleave.schemas.Schemas;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.ConsistencyToken;
import dev.wayleave.tenants.Revisions;
import dev.wayleave.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NavigableSet;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Answers what a subject may access and who may access a resource. Requests must have been validated. */
@Service
public class Lists {

    private static final String NAME = "[a-z][a-z0-9_]{0,63}";
    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 200;
    /** Candidates that one page may check. A page can be shorter than its limit because of this. */
    private static final int MAX_CHECKS = 1_000;
    /** No further candidate is checked after this time. */
    private static final long MAX_TIME = Duration.ofSeconds(2).toNanos();

    /** The next page takes the state from {@code cursor}, so it cannot have a {@code consistency} of its own. */
    public record ResourcesRequest(
            @NotNull @Pattern(regexp = NAME) String type,
            @NotNull @Pattern(regexp = NAME) String permission,
            @NotNull Subject subject,
            @Valid @Nullable Consistency consistency,
            @Nullable String cursor,
            @Nullable @Min(1) @Max(MAX_LIMIT) Integer limit) {}

    /** Lists the single objects of {@code type} that have the permission. */
    public record SubjectsRequest(
            @NotNull ObjectRef resource,
            @NotNull @Pattern(regexp = NAME) String permission,
            @NotNull @Pattern(regexp = NAME) String type,
            @Valid @Nullable Consistency consistency,
            @Nullable String cursor,
            @Nullable @Min(1) @Max(MAX_LIMIT) Integer limit) {}

    /** {@code nextCursor} is null on the last page. Only this tells the end: a page can have fewer items than asked for. */
    public record ObjectPage(
            long revision,
            String token,
            List<ObjectRef> items,
            @Nullable String nextCursor) {}

    private final Snapshots snapshots;
    private final Revisions revisions;
    private final Schemas schemas;
    private final Evaluation evaluation;
    private final ListCursor.Codec cursors;

    Lists(Snapshots snapshots, Revisions revisions, Schemas schemas, Evaluation evaluation, ListCursor.Codec cursors) {
        this.snapshots = snapshots;
        this.revisions = revisions;
        this.schemas = schemas;
        this.evaluation = evaluation;
        this.cursors = cursors;
    }

    /** The objects of a type that the subject has the permission on. */
    public ObjectPage resources(Caller caller, ResourcesRequest request) {
        String question = String.join(
                "\n",
                "resources",
                request.type(),
                request.permission(),
                request.subject().toString());
        ListCursor start = start(caller, question, request.consistency(), request.cursor());
        Schema schema = schemas.atCommitted(caller.tenant(), start.state().revision());
        Place wanted = new Place(request.type(), request.permission());
        refuse("not_in_schema", schema.problemWith(wanted).or(() -> schema.problemWith(request.subject())));
        refuse("single_subject_needed", schema.cannotAnswer(wanted, request.subject()));
        return goOn(
                request.cursor(),
                () -> page(
                        caller,
                        question,
                        start,
                        request.type(),
                        request.limit(),
                        evaluation.resources(caller.tenant(), start.state(), wanted, request.subject()),
                        schema.isUnconditional(wanted)
                                ? id -> true
                                : id -> evaluation
                                        .check(
                                                caller.tenant(),
                                                start.state(),
                                                new SubjectSet(new ObjectRef(request.type(), id), request.permission()),
                                                request.subject())
                                        .allowed()));
    }

    /** The objects of a type, for example users, that have the permission on the resource. */
    public ObjectPage subjects(Caller caller, SubjectsRequest request) {
        String question = String.join(
                "\n",
                "subjects",
                request.type(),
                request.permission(),
                request.resource().toString());
        ListCursor start = start(caller, question, request.consistency(), request.cursor());
        Schema schema = schemas.atCommitted(caller.tenant(), start.state().revision());
        SubjectSet resource = new SubjectSet(request.resource(), request.permission());
        Place place = new Place(request.resource().type(), request.permission());
        refuse("not_in_schema", schema.problemWith(place).or(() -> schema.problemWithType(request.type())));
        return goOn(
                request.cursor(),
                () -> page(
                        caller,
                        question,
                        start,
                        request.type(),
                        request.limit(),
                        evaluation.subjects(caller.tenant(), start.state(), resource, request.type()),
                        schema.isUnconditional(place)
                                ? id -> true
                                : id -> evaluation
                                        .check(
                                                caller.tenant(),
                                                start.state(),
                                                resource,
                                                new Subject.One(new ObjectRef(request.type(), id)))
                                        .allowed()));
    }

    private ListCursor start(
            Caller caller, String question, @Nullable Consistency consistency, @Nullable String cursor) {
        if (cursor == null) {
            return new ListCursor(
                    snapshots.choose(caller, consistency == null ? Consistency.DEFAULT : consistency), "");
        }
        if (consistency != null) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST, "bad_request", "The cursor decides the state. Leave out the consistency.");
        }
        ListCursor start = cursors.read(caller.tenant(), question, cursor);
        // A later state than the latest one was lost with the database. Answers about it would be about something else.
        if (!revisions.isReadable(caller.tenant(), start.state().revision())
                || (start.state().compareTo(caller.latest().state()) > 0
                        && start.state()
                                        .compareTo(revisions
                                                .latest(caller.tenant())
                                                .state())
                                > 0)) {
            throw expired();
        }
        return start;
    }

    /** Sending a request again helps if its state was cleaned up meanwhile, but a cursor always names the same state. */
    private static <T> T goOn(@Nullable String cursor, Supplier<T> list) {
        try {
            return list.get();
        } catch (ApiException e) {
            throw cursor != null && e.code().equals("state_expired") ? expired() : e;
        }
    }

    private static ApiException expired() {
        return new ApiException(
                HttpStatus.GONE, "cursor_expired", "The list is too old to go on. Start again without a cursor.");
    }

    private ObjectPage page(
            Caller caller,
            String question,
            ListCursor start,
            String type,
            @Nullable Integer wanted,
            NavigableSet<String> candidates,
            Predicate<String> allowed) {
        int limit = wanted == null ? DEFAULT_LIMIT : wanted;
        List<ObjectRef> items = new ArrayList<>();
        Iterator<String> rest = candidates.tailSet(start.after(), false).iterator();
        String last = start.after();
        long begin = System.nanoTime();
        // Every page gets further by at least one candidate.
        for (int checks = 0;
                rest.hasNext()
                        && items.size() < limit
                        && checks < MAX_CHECKS
                        && (checks == 0 || System.nanoTime() - begin < MAX_TIME);
                checks++) {
            last = rest.next();
            if (allowed.test(last)) {
                items.add(new ObjectRef(type, last));
            }
        }
        return new ObjectPage(
                start.state().revision(),
                ConsistencyToken.of(caller.tenant(), start.state()),
                items,
                rest.hasNext() ? cursors.write(caller.tenant(), question, new ListCursor(start.state(), last)) : null);
    }

    private static void refuse(String code, Optional<String> problem) {
        if (problem.isPresent()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, code, problem.get());
        }
    }
}
