package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.google.protobuf.Empty;
import com.google.protobuf.Timestamp;
import com.google.protobuf.UnknownFieldSet;
import com.google.rpc.ErrorInfo;
import dev.wayleave.Api.Client;
import dev.wayleave.api.v1.AuthorizationGrpc;
import dev.wayleave.api.v1.AuthorizationGrpc.AuthorizationBlockingStub;
import dev.wayleave.api.v1.Change;
import dev.wayleave.api.v1.Change.Operation;
import dev.wayleave.api.v1.Changed;
import dev.wayleave.api.v1.CheckRequest;
import dev.wayleave.api.v1.CheckResponse;
import dev.wayleave.api.v1.Consistency;
import dev.wayleave.api.v1.ListResourcesRequest;
import dev.wayleave.api.v1.ListResponse;
import dev.wayleave.api.v1.ListSubjectsRequest;
import dev.wayleave.api.v1.Precondition;
import dev.wayleave.api.v1.Step;
import dev.wayleave.api.v1.WatchRequest;
import dev.wayleave.api.v1.WatchResponse;
import dev.wayleave.api.v1.WriteRequest;
import io.grpc.CallOptions;
import io.grpc.Context;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.ProtoUtils;
import io.grpc.protobuf.StatusProto;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.MetadataUtils;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.grpc.server.lifecycle.GrpcServerLifecycle;
import org.springframework.http.HttpMethod;

/** The gRPC API over a real connection. The rules are tested over HTTP, here it is about the way there and back. */
@IntegrationTest
@Timeout(60)
class GrpcTest {

    @Autowired
    Api api;

    @Autowired
    GrpcServerLifecycle server;

    private ManagedChannel channel;

    @BeforeEach
    void connect() {
        channel = ManagedChannelBuilder.forAddress("127.0.0.1", server.getPort())
                .usePlaintext()
                .build();
    }

    @AfterEach
    void disconnect() {
        channel.shutdownNow();
    }

    private AuthorizationBlockingStub with(String header) {
        Metadata headers = new Metadata();
        headers.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), header);
        return AuthorizationGrpc.newBlockingStub(channel)
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
    }

    private AuthorizationBlockingStub with(Client client) {
        return with("Bearer " + client.secret());
    }

    private static WriteRequest write(Operation operation, String... relationships) {
        WriteRequest.Builder write = WriteRequest.newBuilder();
        for (String one : relationships) {
            write.addChanges(Change.newBuilder().setOperation(operation).setRelationship(one));
        }
        return write.build();
    }

    private static CheckRequest check(String resource, String permission, String subject) {
        return CheckRequest.newBuilder()
                .setResource(resource)
                .setPermission(permission)
                .setSubject(subject)
                .build();
    }

    private static void fails(ThrowingCallable call, Code code, String reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(StatusRuntimeException.class, e -> {
            assertThat(e.getStatus().getCode()).isEqualTo(code);
            assertThat(StatusProto.fromThrowable(e).getDetailsList())
                    .singleElement()
                    .satisfies(
                            detail -> assertThat(detail.unpack(ErrorInfo.class).getReason())
                                    .isEqualTo(reason));
        });
    }

    @Test
    void writesAndChecksWithReasons() {
        Client tenant = api.documents();
        AuthorizationBlockingStub stub = with(tenant);
        String token = stub.write(write(
                        Operation.OPERATION_CREATE,
                        "document:a#viewer@group:staff#member",
                        "group:staff#member@user:anna"))
                .getToken();
        CheckResponse yes = stub.check(check("document:a", "viewer", "user:anna").toBuilder()
                .setConsistency(Consistency.newBuilder().setAtLeast(token))
                .setExplain(true)
                .build());
        assertThat(yes.getAllowed()).isTrue();
        assertThat(yes.getExplanation(0).getQuestion()).isEqualTo("document:a#viewer");
        assertThat(yes.getExplanation(0).getComplete()).isTrue();
        assertThat(yes.getExplanationList().stream()
                        .flatMap(step -> step.getPathList().stream())
                        .toList())
                .contains("document:a#viewer@group:staff#member", "group:staff#member@user:anna");
        CheckResponse no = stub.check(check("document:a", "viewer", "user:eve").toBuilder()
                .setConsistency(Consistency.newBuilder().setMinimizeLatency(Empty.getDefaultInstance()))
                .build());
        assertThat(no.getAllowed()).isFalse();
        assertThat(no.getExplanationList()).isEmpty();
        // Both ways lead to the same data.
        assertThat(tenant.allowed("document:a", "viewer", "user:anna")).isTrue();
        stub.write(write(Operation.OPERATION_DELETE, "group:staff#member@user:anna"));
        assertThat(stub.check(check("document:a", "viewer", "user:anna")).getAllowed())
                .isFalse();
    }

    @Test
    void theStepsOfAnExplanationKeepTheirPlace() {
        Client tenant = api.tenant();
        tenant.schema("""
                        type user {}
                        type folder { relation viewer: user  permission view = viewer }
                        type document { relation parent: folder  relation banned: user
                          permission view = parent->view - banned }
                        """).expect(200);
        tenant.touch("document:a#parent@folder:f", "folder:f#viewer@user:anna");
        List<Step> steps = with(tenant)
                .check(check("document:a", "view", "user:anna").toBuilder()
                        .setExplain(true)
                        .build())
                .getExplanationList();
        assertThat(steps)
                .extracting(Step::getQuestion)
                .containsExactly(
                        "document:a#view",
                        "document:a#parent->view",
                        "folder:f#view",
                        "folder:f#viewer",
                        "document:a#banned");
        assertThat(steps).extracting(Step::getDepth).containsExactly(0, 1, 2, 3, 1);
        assertThat(steps).extracting(Step::getAllowed).containsExactly(true, true, true, true, false);
    }

    @Test
    void listsPageByPage() {
        AuthorizationBlockingStub stub = with(api.documents());
        stub.write(write(
                Operation.OPERATION_TOUCH,
                IntStream.range(0, 7)
                        .mapToObj(i -> "document:d" + i + "#viewer@user:anna")
                        .toArray(String[]::new)));
        ListResourcesRequest question = ListResourcesRequest.newBuilder()
                .setType("document")
                .setPermission("viewer")
                .setSubject("user:anna")
                .setLimit(3)
                .build();
        List<String> all = new ArrayList<>();
        String cursor = "";
        do {
            ListResponse page =
                    stub.listResources(question.toBuilder().setCursor(cursor).build());
            all.addAll(page.getItemsList());
            cursor = page.getNextCursor();
        } while (!cursor.isEmpty());
        assertThat(all)
                .containsExactlyElementsOf(
                        IntStream.range(0, 7).mapToObj(i -> "document:d" + i).toList());
        assertThat(stub.listSubjects(ListSubjectsRequest.newBuilder()
                                .setResource("document:d0")
                                .setPermission("viewer")
                                .setType("user")
                                .build())
                        .getItemsList())
                .containsExactly("user:anna");
    }

    @Test
    void failuresHaveTheCodesOfTheHttpApi() {
        AuthorizationBlockingStub stub = with(api.documents());
        String one = "document:a#viewer@user:anna";
        stub.write(write(Operation.OPERATION_CREATE, one));
        fails(
                () -> stub.write(write(Operation.OPERATION_CREATE, one)),
                Code.FAILED_PRECONDITION,
                "relationship_exists");
        fails(
                () -> stub.write(write(Operation.OPERATION_TOUCH, "document:b#viewer@user:anna").toBuilder()
                        .addPreconditions(
                                Precondition.newBuilder().setExists(false).setRelationship(one))
                        .build()),
                Code.FAILED_PRECONDITION,
                "precondition_failed");
        assertThat(stub.check(check("document:b", "viewer", "user:anna")).getAllowed())
                .isFalse();
        fails(() -> stub.check(check("document:a", "view", "user:anna")), Code.FAILED_PRECONDITION, "not_in_schema");
        fails(
                () -> stub.check(check("document:a", "viewer", "user:anna").toBuilder()
                        .setConsistency(Consistency.newBuilder().setAtLeast("wt_x"))
                        .build()),
                Code.INVALID_ARGUMENT,
                "invalid_token");
    }

    /** Everything that is missing in a message arrives as empty, 0 or false, and must not mean something. */
    @Test
    void whatIsMissingOrOddIsRefused() {
        AuthorizationBlockingStub stub = with(api.documents());
        String one = "document:a#viewer@user:anna";
        for (CheckRequest wrong : List.of(
                CheckRequest.getDefaultInstance(),
                check("", "viewer", "user:anna"),
                check("document:a", "viewer", ""),
                check("document:a", "viewer", "user:a b"))) {
            fails(() -> stub.check(wrong), Code.INVALID_ARGUMENT, "bad_request");
        }
        fails(() -> stub.check(check("document:a", "", "user:anna")), Code.INVALID_ARGUMENT, "invalid_request");
        fails(() -> stub.write(WriteRequest.getDefaultInstance()), Code.INVALID_ARGUMENT, "invalid_request");
        fails(() -> stub.write(write(Operation.OPERATION_UNSPECIFIED, one)), Code.INVALID_ARGUMENT, "invalid_request");
        fails(
                () -> stub.write(WriteRequest.newBuilder()
                        .addChanges(Change.newBuilder().setOperationValue(9).setRelationship(one))
                        .build()),
                Code.INVALID_ARGUMENT,
                "bad_request");
        fails(() -> stub.write(ending(one, Long.MAX_VALUE)), Code.INVALID_ARGUMENT, "bad_request");
        fails(() -> stub.write(ending(one, 0)), Code.FAILED_PRECONDITION, "expires_in_the_past");
        fails(
                () -> stub.write(WriteRequest.newBuilder()
                        .addChanges(Change.newBuilder()
                                .setOperation(Operation.OPERATION_TOUCH)
                                .setRelationship(one)
                                .setExpiresAt(Timestamp.newBuilder()
                                        .setSeconds(Long.MAX_VALUE)
                                        .setNanos(Integer.MAX_VALUE)))
                        .build()),
                Code.INVALID_ARGUMENT,
                "bad_request");
        // Forgotten, this would mean the opposite of what most want.
        fails(
                () -> stub.write(write(Operation.OPERATION_TOUCH, one).toBuilder()
                        .addPreconditions(Precondition.newBuilder().setRelationship(one))
                        .build()),
                Code.INVALID_ARGUMENT,
                "invalid_request");
        fails(
                () -> stub.watch(WatchRequest.newBuilder().setAfter("").build()).hasNext(),
                Code.INVALID_ARGUMENT,
                "invalid_token");
        for (int limit : new int[] {-1, 201}) {
            fails(
                    () -> stub.listResources(ListResourcesRequest.newBuilder()
                            .setType("document")
                            .setPermission("viewer")
                            .setSubject("user:anna")
                            .setLimit(limit)
                            .build()),
                    Code.INVALID_ARGUMENT,
                    "invalid_request");
        }
    }

    /** An end that arrives in another type would otherwise be ignored, and the access would stay. */
    @Test
    void unknownFieldsAreRefused() {
        AuthorizationBlockingStub stub = with(api.documents());
        UnknownFieldSet end = UnknownFieldSet.newBuilder()
                .addField(
                        3,
                        UnknownFieldSet.Field.newBuilder()
                                .addVarint(4_102_444_800L)
                                .build())
                .build();
        Change change = Change.newBuilder()
                .setOperation(Operation.OPERATION_TOUCH)
                .setRelationship("document:a#viewer@user:anna")
                .setUnknownFields(end)
                .build();
        fails(
                () -> stub.write(WriteRequest.newBuilder().addChanges(change).build()),
                Code.INVALID_ARGUMENT,
                "bad_request");
        assertThat(stub.check(check("document:a", "viewer", "user:anna")).getAllowed())
                .isFalse();
        fails(
                () -> stub.check(check("document:a", "viewer", "user:anna").toBuilder()
                        .setConsistency(Consistency.newBuilder().setUnknownFields(end))
                        .build()),
                Code.INVALID_ARGUMENT,
                "bad_request");
        fails(
                () -> stub.watch(WatchRequest.newBuilder().setUnknownFields(end).build())
                        .hasNext(),
                Code.INVALID_ARGUMENT,
                "bad_request");
    }

    @Test
    void aStreamSaysWhyItEnds() {
        Client admin = api.documents();
        var key = admin.send(HttpMethod.POST, "/v1/keys", Map.of("name", "reader", "role", "READER"))
                .expect(201);
        Iterator<WatchResponse> stream = with("Bearer " + key.text("secret")).watch(WatchRequest.getDefaultInstance());
        stream.next();
        admin.send(HttpMethod.DELETE, "/v1/keys/" + key.text("id"), null);
        fails(stream::hasNext, Code.UNAUTHENTICATED, "unauthenticated");
    }

    /** A tenant has 20 streams. Those that were given up must not stand in the way of new ones. */
    @Test
    void cancelledStreamsMakeRoomAtOnce() {
        AuthorizationBlockingStub stub = with(api.documents());
        for (int round = 0; round < 2; round++) {
            Context.CancellableContext listeners = Context.current().withCancellation();
            listeners.run(() -> {
                for (int i = 0; i < 20; i++) {
                    await().atMost(Duration.ofSeconds(5))
                            .ignoreExceptions()
                            .until(() -> listeners.call(() -> !stub.watch(WatchRequest.getDefaultInstance())
                                    .next()
                                    .hasWritten()));
                }
            });
            listeners.cancel(null);
        }
    }

    /** Too much for the headers of an answer, where gRPC puts errors. */
    @Test
    void manyMistakesStillGiveAReason() {
        WriteRequest.Builder write = WriteRequest.newBuilder();
        for (int i = 0; i < 1_000; i++) {
            write.addChanges(Change.newBuilder()
                    .setOperation(Operation.OPERATION_DELETE)
                    .setRelationship("document:d" + i + "#viewer@user:anna")
                    .setExpiresAt(Timestamp.newBuilder().setSeconds(4_000_000_000L)));
        }
        AuthorizationBlockingStub stub = with(api.documents());
        fails(() -> stub.write(write.build()), Code.INVALID_ARGUMENT, "invalid_request");
        fails(
                () -> stub.check(check("document:a", "viewer", "user:" + "\u20ac".repeat(20_000))),
                Code.INVALID_ARGUMENT,
                "bad_request");
    }

    /** The key is looked up for every call, so one connection must not start any number of them. */
    @Test
    void aConnectionHasALimitedNumberOfCalls() {
        for (int tenant = 0; tenant < 5; tenant++) {
            AuthorizationBlockingStub stub = with(api.documents());
            for (int stream = 0; stream < 20; stream++) {
                assertThat(stub.watch(WatchRequest.getDefaultInstance()).next().hasWritten())
                        .isFalse();
            }
        }
        CheckRequest question = check("document:a", "viewer", "user:anna");
        assertThatThrownBy(() -> with(api.documents())
                        .withDeadlineAfter(1, TimeUnit.SECONDS)
                        .check(question))
                .isInstanceOfSatisfying(
                        StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Code.DEADLINE_EXCEEDED));
    }

    private static WriteRequest ending(String relationship, long second) {
        return WriteRequest.newBuilder()
                .addChanges(Change.newBuilder()
                        .setOperation(Operation.OPERATION_TOUCH)
                        .setRelationship(relationship)
                        .setExpiresAt(Timestamp.newBuilder().setSeconds(second)))
                .build();
    }

    @Test
    void everyCallNeedsAKeyWithTheRightRole() {
        Client admin = api.documents();
        CheckRequest question = check("document:a", "viewer", "user:anna");
        for (AuthorizationBlockingStub nobody : List.of(
                AuthorizationGrpc.newBlockingStub(channel),
                with("Bearer wrong"),
                with("Bearer "),
                with(admin.secret()),
                with("Basic " + admin.secret()))) {
            fails(() -> nobody.check(question), Code.UNAUTHENTICATED, "unauthenticated");
            fails(
                    () -> nobody.watch(WatchRequest.getDefaultInstance()).hasNext(),
                    Code.UNAUTHENTICATED,
                    "unauthenticated");
        }
        var key = admin.send(HttpMethod.POST, "/v1/keys", Map.of("name", "reader", "role", "READER"))
                .expect(201);
        AuthorizationBlockingStub reader = with("Bearer " + key.text("secret"));
        assertThat(reader.check(question).getAllowed()).isFalse();
        fails(
                () -> reader.write(write(Operation.OPERATION_TOUCH, "document:a#viewer@user:anna")),
                Code.PERMISSION_DENIED,
                "forbidden");
        admin.send(HttpMethod.DELETE, "/v1/keys/" + key.text("id"), null);
        fails(() -> reader.check(question), Code.UNAUTHENTICATED, "unauthenticated");
        // One tenant does not see the other.
        admin.touch("document:a#viewer@user:anna");
        assertThat(with(api.documents()).check(question).getAllowed()).isFalse();
    }

    /** Health, reflection or whatever a library may add is not open by accident. */
    @Test
    void otherServicesAreNotThere() {
        for (String service :
                List.of("grpc.health.v1.Health/Check", "grpc.reflection.v1.ServerReflection/ServerReflectionInfo")) {
            MethodDescriptor<Empty, Empty> method = MethodDescriptor.<Empty, Empty>newBuilder()
                    .setType(MethodDescriptor.MethodType.UNARY)
                    .setFullMethodName(service)
                    .setRequestMarshaller(ProtoUtils.marshaller(Empty.getDefaultInstance()))
                    .setResponseMarshaller(ProtoUtils.marshaller(Empty.getDefaultInstance()))
                    .build();
            assertThatThrownBy(() -> ClientCalls.blockingUnaryCall(
                            channel, method, CallOptions.DEFAULT, Empty.getDefaultInstance()))
                    .as(service)
                    .isInstanceOfSatisfying(
                            StatusRuntimeException.class,
                            e -> assertThat(e.getStatus().getCode()).isIn(Code.UNIMPLEMENTED, Code.UNAUTHENTICATED));
        }
    }

    @Test
    void watchesFromATokenOn() {
        Client tenant = api.documents();
        AuthorizationBlockingStub stub = with(tenant);
        String start = stub.write(write(Operation.OPERATION_TOUCH, "document:a#viewer@user:anna"))
                .getToken();
        Instant end = Instant.parse("2100-01-01T00:00:00Z");
        stub.write(ending("document:a#viewer@user:anna", end.getEpochSecond()));
        tenant.schema(Api.DOCUMENTS).expect(200);
        Iterator<WatchResponse> stream =
                stub.watch(WatchRequest.newBuilder().setAfter(start).build());
        WatchResponse position = stream.next();
        assertThat(position.hasWritten()).isFalse();
        assertThat(position.getToken()).isEqualTo(start);
        WatchResponse changed = stream.next();
        assertThat(changed.getWritten().getChangesList())
                .extracting(Changed::getCreated)
                .containsExactly(false, true);
        assertThat(changed.getWritten().getChanges(0).hasExpiresAt()).isFalse();
        assertThat(changed.getWritten().getChanges(1).getExpiresAt().getSeconds())
                .isEqualTo(end.getEpochSecond());
        assertThat(stream.next().getWritten().getSchemaVersion()).isEqualTo(2);
        // What is written while the stream is open arrives too.
        String token = stub.write(write(Operation.OPERATION_DELETE, "document:a#viewer@user:anna"))
                .getToken();
        WatchResponse last = stream.next();
        assertThat(last.getToken()).isEqualTo(token);
        assertThat(last.getWritten().getChanges(0).getCreated()).isFalse();
        fails(
                () -> with(api.documents())
                        .watch(WatchRequest.newBuilder().setAfter(start).build())
                        .hasNext(),
                Code.INVALID_ARGUMENT,
                "invalid_token");
    }

    /** A token that knows what had expired must not be replaced by one that does not. */
    @Test
    void thePositionKeepsWhatHadExpired() {
        AuthorizationBlockingStub stub = with(api.documents());
        Instant end = Instant.now().plusSeconds(2);
        stub.write(ending("document:a#viewer@user:anna", end.getEpochSecond()));
        CheckRequest question = check("document:a", "viewer", "user:anna");
        await().until(() -> !stub.check(question).getAllowed());
        String token = stub.check(question).getToken();
        assertThat(stub.watch(WatchRequest.newBuilder().setAfter(token).build())
                        .next()
                        .getToken())
                .isEqualTo(token);
    }

    /** More than fits into the buffers between the two, for a listener that starts to read late. */
    @Test
    void aSlowListenerGetsEverything() throws Exception {
        AuthorizationBlockingStub stub = with(api.documents());
        String start = stub.write(write(Operation.OPERATION_TOUCH, "document:a#viewer@user:anna"))
                .getToken();
        List<String> tokens = new ArrayList<>();
        for (int write = 0; write < 30; write++) {
            String name = "document:" + "x".repeat(60) + write + "x";
            tokens.add(stub.write(write(
                            Operation.OPERATION_TOUCH,
                            IntStream.range(0, 500)
                                    .mapToObj(i -> name + i + "#viewer@user:anna")
                                    .toArray(String[]::new)))
                    .getToken());
        }
        Iterator<WatchResponse> stream =
                stub.watch(WatchRequest.newBuilder().setAfter(start).build());
        stream.next();
        Thread.sleep(1_000);
        for (String token : tokens) {
            WatchResponse event = stream.next();
            assertThat(event.getToken()).isEqualTo(token);
            assertThat(event.getWritten().getChangesCount()).isEqualTo(500);
        }
    }
}
