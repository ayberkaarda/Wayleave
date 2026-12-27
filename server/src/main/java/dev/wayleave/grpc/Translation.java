package dev.wayleave.grpc;

import com.google.protobuf.Message;
import com.google.protobuf.Timestamp;
import dev.wayleave.api.v1.Change;
import dev.wayleave.api.v1.Changed;
import dev.wayleave.api.v1.ListResponse;
import dev.wayleave.api.v1.Step;
import dev.wayleave.api.v1.WatchResponse;
import dev.wayleave.api.v1.Written;
import dev.wayleave.checks.Consistency;
import dev.wayleave.checks.Consistency.Mode;
import dev.wayleave.checks.Lists;
import dev.wayleave.domain.Explanation;
import dev.wayleave.domain.ObjectRef;
import dev.wayleave.domain.Relationship;
import dev.wayleave.relationships.WriteRequest;
import dev.wayleave.relationships.WriteRequest.Operation;
import dev.wayleave.watch.WatchEvent;
import dev.wayleave.web.ApiException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;

/** Between the messages of the API and the requests and answers that both APIs share. */
final class Translation {

    private Translation() {}

    /**
     * What this version does not know could be what matters, for example when an access ends. Protobuf drops it without a
     * word.
     */
    static void refuseUnknown(Message message) {
        if (!message.getUnknownFields().asMap().isEmpty()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "bad_request",
                    "%s has a field that this version does not know, or one of another type."
                            .formatted(message.getDescriptorForType().getName()));
        }
        for (Object value : message.getAllFields().values()) {
            for (Object one : value instanceof List<?> list ? list : List.of(value)) {
                if (one instanceof Message inner) {
                    refuseUnknown(inner);
                }
            }
        }
    }

    /** In a message, what is missing is empty. */
    static @Nullable String optional(String text) {
        return text.isEmpty() ? null : text;
    }

    static @Nullable Integer optional(int number) {
        return number == 0 ? null : number;
    }

    static @Nullable Consistency consistency(dev.wayleave.api.v1.Consistency consistency) {
        return switch (consistency.getRequirementCase()) {
            case REQUIREMENT_NOT_SET -> null;
            case FULL -> new Consistency(Mode.FULL, null);
            case AT_LEAST -> new Consistency(Mode.AT_LEAST, consistency.getAtLeast());
            case MINIMIZE_LATENCY -> new Consistency(Mode.MINIMIZE_LATENCY, null);
        };
    }

    static WriteRequest write(dev.wayleave.api.v1.WriteRequest request) {
        return new WriteRequest(
                request.getPreconditionsList().stream()
                        .map(one -> new WriteRequest.Precondition(
                                one.hasExists() ? one.getExists() : null, Relationship.parse(one.getRelationship())))
                        .toList(),
                request.getChangesList().stream().map(Translation::change).toList());
    }

    private static WriteRequest.Change change(Change change) {
        return new WriteRequest.Change(
                switch (change.getOperation()) {
                    case OPERATION_CREATE -> Operation.CREATE;
                    case OPERATION_TOUCH -> Operation.TOUCH;
                    case OPERATION_DELETE -> Operation.DELETE;
                    // Refused with the other rules for requests.
                    case OPERATION_UNSPECIFIED -> null;
                    case UNRECOGNIZED -> throw new IllegalArgumentException("There is no such operation.");
                },
                Relationship.parse(change.getRelationship()),
                change.hasExpiresAt() ? instant(change.getExpiresAt()) : null);
    }

    static List<Step> steps(Explanation explanation) {
        List<Step> steps = new ArrayList<>();
        add(explanation, 0, steps);
        return steps;
    }

    private static void add(Explanation explanation, int depth, List<Step> steps) {
        steps.add(Step.newBuilder()
                .setDepth(depth)
                .setQuestion(explanation.question())
                .setRule(explanation.rule())
                .setAllowed(explanation.allowed())
                .addAllPath(
                        explanation.path().stream().map(Relationship::toString).toList())
                .setComplete(explanation.complete())
                .build());
        for (Explanation one : explanation.because()) {
            add(one, depth + 1, steps);
        }
    }

    static ListResponse page(Lists.ObjectPage page) {
        ListResponse.Builder response = ListResponse.newBuilder()
                .addAllItems(page.items().stream().map(ObjectRef::toString).toList())
                .setToken(page.token());
        if (page.nextCursor() != null) {
            response.setNextCursor(page.nextCursor());
        }
        return response.build();
    }

    static WatchResponse event(WatchEvent event) {
        Written.Builder written = Written.newBuilder().setAt(timestamp(event.at()));
        if (event.schemaVersion() != null) {
            written.setSchemaVersion(event.schemaVersion());
        }
        for (WatchEvent.Change change : event.changes()) {
            Changed.Builder changed = Changed.newBuilder()
                    .setCreated(change.operation() == WatchEvent.Operation.CREATED)
                    .setRelationship(change.relationship().toString());
            if (change.expiresAt() != null) {
                changed.setExpiresAt(timestamp(change.expiresAt()));
            }
            written.addChanges(changed);
        }
        return WatchResponse.newBuilder()
                .setToken(event.token())
                .setWritten(written)
                .build();
    }

    private static Timestamp timestamp(Instant instant) {
        return Timestamp.newBuilder()
                .setSeconds(instant.getEpochSecond())
                .setNanos(instant.getNano())
                .build();
    }

    private static Instant instant(Timestamp timestamp) {
        if (timestamp.getNanos() < 0 || timestamp.getNanos() > 999_999_999) {
            throw new IllegalArgumentException("The nanoseconds of a time are between 0 and 999,999,999.");
        }
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }
}
