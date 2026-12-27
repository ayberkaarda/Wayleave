package dev.wayleave.grpc;

import com.google.protobuf.Message;
import dev.wayleave.api.v1.AuthorizationGrpc.AuthorizationImplBase;
import dev.wayleave.api.v1.CheckRequest;
import dev.wayleave.api.v1.CheckResponse;
import dev.wayleave.api.v1.ListResourcesRequest;
import dev.wayleave.api.v1.ListResponse;
import dev.wayleave.api.v1.ListSubjectsRequest;
import dev.wayleave.api.v1.WatchRequest;
import dev.wayleave.api.v1.WatchResponse;
import dev.wayleave.api.v1.WriteRequest;
import dev.wayleave.api.v1.WriteResponse;
import dev.wayleave.checks.Checks;
import dev.wayleave.checks.Lists;
import dev.wayleave.domain.ObjectRef;
import dev.wayleave.domain.Subject;
import dev.wayleave.relationships.WriteService;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.ConsistencyToken;
import dev.wayleave.tenants.State;
import dev.wayleave.watch.WatchStreams;
import dev.wayleave.web.ApiException;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.time.DateTimeException;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** The gRPC API. It only translates: rules and limits are the ones of the HTTP API (docs/adr/0012). */
@Service
class AuthorizationService extends AuthorizationImplBase {

    private static final int SHOWN_VIOLATIONS = 3;

    private final Checks checks;
    private final Lists lists;
    private final WriteService writes;
    private final WatchStreams streams;
    private final Validator validator;

    AuthorizationService(Checks checks, Lists lists, WriteService writes, WatchStreams streams, Validator validator) {
        this.checks = checks;
        this.lists = lists;
        this.writes = writes;
        this.streams = streams;
        this.validator = validator;
    }

    @Override
    public void check(CheckRequest request, StreamObserver<CheckResponse> observer) {
        answer(observer, caller -> {
            Checks.CheckResponse answer = checks.check(
                    caller,
                    valid(
                            request,
                            () -> new Checks.CheckRequest(
                                    ObjectRef.parse(request.getResource()),
                                    request.getPermission(),
                                    Subject.parse(request.getSubject()),
                                    Translation.consistency(request.getConsistency()))));
            CheckResponse.Builder response =
                    CheckResponse.newBuilder().setAllowed(answer.allowed()).setToken(answer.token());
            if (request.getExplain()) {
                response.addAllExplanation(Translation.steps(answer.explanation()));
            }
            return response.build();
        });
    }

    @Override
    public void listResources(ListResourcesRequest request, StreamObserver<ListResponse> observer) {
        answer(
                observer,
                caller -> Translation.page(lists.resources(
                        caller,
                        valid(
                                request,
                                () -> new Lists.ResourcesRequest(
                                        request.getType(),
                                        request.getPermission(),
                                        Subject.parse(request.getSubject()),
                                        Translation.consistency(request.getConsistency()),
                                        Translation.optional(request.getCursor()),
                                        Translation.optional(request.getLimit()))))));
    }

    @Override
    public void listSubjects(ListSubjectsRequest request, StreamObserver<ListResponse> observer) {
        answer(
                observer,
                caller -> Translation.page(lists.subjects(
                        caller,
                        valid(
                                request,
                                () -> new Lists.SubjectsRequest(
                                        ObjectRef.parse(request.getResource()),
                                        request.getPermission(),
                                        request.getType(),
                                        Translation.consistency(request.getConsistency()),
                                        Translation.optional(request.getCursor()),
                                        Translation.optional(request.getLimit()))))));
    }

    @Override
    public void write(WriteRequest request, StreamObserver<WriteResponse> observer) {
        answer(observer, caller -> {
            var write = valid(request, () -> Translation.write(request));
            long revision = writes.write(caller.tenant(), caller.keyId(), write.preconditions(), write.changes());
            return WriteResponse.newBuilder()
                    .setToken(ConsistencyToken.of(caller.tenant(), State.written(revision)))
                    .build();
        });
    }

    @Override
    public void watch(WatchRequest request, StreamObserver<WatchResponse> observer) {
        Caller caller = KeyInterceptor.CALLER.get();
        try {
            Translation.refuseUnknown(request);
            streams.start(
                    caller,
                    request.hasAfter() ? request.getAfter() : null,
                    new WatchListener(caller, (ServerCallStreamObserver<WatchResponse>) observer));
        } catch (RuntimeException e) {
            observer.onError(Statuses.of(e));
        }
    }

    private static <T> void answer(StreamObserver<T> observer, Function<Caller, T> question) {
        T answer;
        try {
            answer = question.apply(KeyInterceptor.CALLER.get());
        } catch (RuntimeException e) {
            observer.onError(Statuses.of(e));
            return;
        }
        observer.onNext(answer);
        observer.onCompleted();
    }

    /** Applies the rules that Spring applies to requests over HTTP. */
    private <T> T valid(Message message, Supplier<T> translation) {
        T request;
        try {
            Translation.refuseUnknown(message);
            request = translation.get();
        } catch (IllegalArgumentException | DateTimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "bad_request", String.valueOf(e.getMessage()));
        }
        List<String> violations = validator.validate(request).stream()
                .map(AuthorizationService::text)
                .sorted()
                .toList();
        if (!violations.isEmpty()) {
            int more = violations.size() - SHOWN_VIOLATIONS;
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "invalid_request",
                    violations.stream().limit(SHOWN_VIOLATIONS).collect(Collectors.joining(", "))
                            + (more > 0 ? " and " + more + " more" : ""));
        }
        return request;
    }

    private static String text(ConstraintViolation<?> violation) {
        return violation.getPropertyPath() + " " + violation.getMessage();
    }
}
