package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import dev.wayleave.Api.Client;
import dev.wayleave.client.Change;
import dev.wayleave.client.Consistency;
import dev.wayleave.client.WatchEvent;
import dev.wayleave.client.WayleaveClient;
import dev.wayleave.client.WayleaveException;
import dev.wayleave.relationships.HistoryCleanUp;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;

/** The client library against a real server on a real port. */
// A client that finds nothing to do connects again for ever.
@Timeout(60)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import({Infrastructure.class, Api.class})
class ClientTest {

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    @Autowired
    Api api;

    @Autowired
    HistoryCleanUp cleanUp;

    @LocalServerPort
    int port;

    @AfterEach
    void stopWatching() {
        threads.shutdownNow();
    }

    private WayleaveClient client(String key) {
        return new WayleaveClient(URI.create("http://127.0.0.1:" + port), key);
    }

    @Test
    void asksWritesAndLists() {
        WayleaveClient client = client(api.documents().secret());
        String token = client.write(
                Change.create("document:a#viewer@group:staff#member"),
                Change.touch("group:staff#member@user:anna"),
                Change.touch("document:b#viewer@user:anna").until(Instant.now().plusSeconds(600)));
        assertThat(client.check("document:a", "viewer", "user:anna").allowed()).isTrue();
        assertThat(client.check("document:a", "viewer", "user:eve", Consistency.atLeast(token))
                        .allowed())
                .isFalse();
        WayleaveClient.Page page = client.listResources("document", "viewer", "user:anna", null);
        assertThat(page.items()).containsExactly("document:a", "document:b");
        assertThat(page.nextCursor()).isNull();
        assertThat(client.listSubjects("document:a", "viewer", "user", null).items())
                .containsExactly("user:anna");
        assertThatThrownBy(() -> client.write(Change.create("group:staff#member@user:anna")))
                .isInstanceOfSatisfying(WayleaveException.class, e -> {
                    assertThat(e.status()).isEqualTo(409);
                    assertThat(e.code()).isEqualTo("relationship_exists");
                });
    }

    @Test
    void noAnswerIsAnExceptionAndNotANo() {
        WayleaveClient nobody = new WayleaveClient(URI.create("http://127.0.0.1:1"), "key", Duration.ofSeconds(1));
        assertThatThrownBy(() -> nobody.check("document:a", "viewer", "user:anna"))
                .isInstanceOfSatisfying(
                        WayleaveException.class, e -> assertThat(e.status()).isZero());
        assertThatThrownBy(() -> client("wrong").check("document:a", "viewer", "user:anna"))
                .isInstanceOfSatisfying(
                        WayleaveException.class, e -> assertThat(e.code()).isEqualTo("unauthenticated"));
    }

    /** The consumer dies again and again, each time in the middle of its work, and remembers only the last token. */
    @Test
    void aWatchThatIsKilledAndResumedMissesNothing() throws Exception {
        Client tenant = api.documents();
        WayleaveClient client = client(tenant.secret());
        String start = client.write(Change.touch("document:start#viewer@user:u0"));
        int writers = 4;
        int writes = 60;
        AtomicReference<String> position = new AtomicReference<>(start);
        List<WatchEvent> seen = new CopyOnWriteArrayList<>();
        List<Future<?>> all = IntStream.range(0, writers)
                .<Future<?>>mapToObj(writer -> threads.submit(() -> {
                    for (int i = 0; i < writes; i++) {
                        // Two in each write, so a torn event would show.
                        String document =
                                "document:d" + ThreadLocalRandom.current().nextInt(5);
                        String user = "@user:w" + writer + "x" + i % 7;
                        Change[] both = i % 3 == 2
                                ? new Change[] {
                                    Change.delete(document + "#viewer" + user),
                                    Change.delete(document + "#owner" + user)
                                }
                                : new Change[] {
                                    Change.touch(document + "#viewer" + user), Change.touch(document + "#owner" + user)
                                };
                        client.write(both);
                    }
                }))
                .toList();
        long target = 2 + (long) writers * writes;
        int kills = 0;
        while (seen.isEmpty() || seen.getLast().revision() < target) {
            int patience = 1 + ThreadLocalRandom.current().nextInt(20);
            Future<?> consumer = threads.submit(() -> {
                int[] left = {patience};
                client.watch(position.get(), event -> {
                    if (event.at() == null) {
                        return;
                    }
                    if (left[0]-- == 0 && event.revision() < target) {
                        throw new IllegalStateException("killed");
                    }
                    seen.add(event);
                    position.set(event.token());
                });
                return null;
            });
            await().atMost(Duration.ofSeconds(20))
                    .until(() -> consumer.isDone()
                            || (!seen.isEmpty() && seen.getLast().revision() >= target));
            consumer.cancel(true);
            kills++;
        }
        for (Future<?> one : all) {
            one.get();
        }
        assertThat(kills).isGreaterThan(5);
        assertThat(seen)
                .extracting(WatchEvent::revision)
                .containsExactlyElementsOf(LongStream.rangeClosed(3, 2 + (long) writers * writes)
                        .boxed()
                        .toList());
        // Applying the events leads to what is really stored.
        Set<String> state = new HashSet<>(Set.of("document:start#viewer@user:u0"));
        for (WatchEvent event : seen) {
            for (WatchEvent.RelationshipChange change : event.changes()) {
                assertThat(change.created() ? state.add(change.relationship()) : state.remove(change.relationship()))
                        .isTrue();
            }
            assertThat(state.stream().filter(one -> one.contains("#owner")).count())
                    .isEqualTo(state.size()
                            - 1
                            - state.stream()
                                    .filter(one -> one.contains("#owner"))
                                    .count());
        }
        Set<String> stored = new HashSet<>();
        tenant.get("/v1/relationships?limit=200")
                .expect(200)
                .body()
                .path("items")
                .forEach(item -> stored.add(item.path("relationship").asString()));
        assertThat(state).isEqualTo(stored);
    }

    @Test
    void showsSchemaChangesAndEnds() throws Exception {
        Client tenant = api.documents();
        String start = tenant.changed("TOUCH", "document:a#viewer@user:anna");
        List<WatchEvent> seen = new CopyOnWriteArrayList<>();
        Future<?> consumer = threads.submit(() -> {
            client(tenant.secret()).watch(start, seen::add);
            return null;
        });
        await().until(() -> !seen.isEmpty());
        assertThat(seen.getFirst().token()).isEqualTo(start);
        assertThat(seen.getFirst().changes()).isEmpty();
        client(tenant.secret())
                .write(Change.touch("document:a#viewer@user:anna")
                        .until(Instant.now().plusMillis(700)));
        tenant.schema(Api.DOCUMENTS).expect(200);
        // The end comes as a deletion that nobody asked for.
        await().atMost(Duration.ofSeconds(15)).until(() -> seen.size() == 4);
        consumer.cancel(true);
        assertThat(seen.get(1).changes())
                .extracting(WatchEvent.RelationshipChange::created)
                .containsExactly(false, true);
        assertThat(seen.get(2).schemaVersion()).isEqualTo(2);
        assertThat(seen.get(3).changes()).singleElement().satisfies(end -> {
            assertThat(end.created()).isFalse();
            assertThat(end.expiresAt()).isNotNull();
        });
    }

    @Test
    void aPositionThatWasCleanedUpIsAnError() {
        Client tenant = api.documents();
        String old = tenant.changed("TOUCH", "document:a#viewer@user:anna");
        tenant.delete("document:a#viewer@user:anna");
        cleanUp.run(Duration.ZERO);
        assertThatThrownBy(() -> client(tenant.secret()).watch(old, event -> {}))
                .isInstanceOfSatisfying(WayleaveException.class, e -> {
                    assertThat(e.status()).isEqualTo(410);
                    assertThat(e.code()).isEqualTo("position_expired");
                });
        assertThatThrownBy(() -> client(api.documents().secret()).watch(old, event -> {}))
                .isInstanceOfSatisfying(
                        WayleaveException.class, e -> assertThat(e.code()).isEqualTo("invalid_token"));
    }

    /** The listener has much to catch up on and is slow. What comes after its key was revoked is not for it. */
    @Test
    void aStreamThatIsBehindEndsWithItsKeyToo() throws Exception {
        Client admin = api.documents();
        var key = admin.send(HttpMethod.POST, "/v1/keys", Map.of("name", "slow", "role", "READER"))
                .expect(201);
        String start = admin.changed("TOUCH", "document:a#viewer@user:anna");
        // Large, so that they do not all fit into the buffers between the two.
        for (int write = 0; write < 60; write++) {
            String name = "document:" + "x".repeat(60) + write + "x";
            admin.touch(IntStream.range(0, 500)
                    .mapToObj(i -> name + i + "#viewer@user:anna")
                    .toArray(String[]::new));
        }
        HttpClient http = HttpClient.newHttpClient();
        HttpResponse<InputStream> response = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/watch?after=" + start))
                        .header("Authorization", "Bearer " + key.text("secret"))
                        .build(),
                HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream stream = response.body()) {
            stream.readNBytes(1_000);
            admin.send(HttpMethod.DELETE, "/v1/keys/" + key.text("id"), null);
            // Longer than the server goes on without asking for the key again.
            Thread.sleep(600);
            String rest = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertThat(rest.lines().filter(line -> line.equals("event:write")).count())
                    .isLessThan(59);
        }
    }

    @Test
    void aStreamEndsWithItsKey() throws Exception {
        Client admin = api.documents();
        var key = admin.send(HttpMethod.POST, "/v1/keys", Map.of("name", "watcher", "role", "READER"))
                .expect(201);
        List<WatchEvent> seen = new CopyOnWriteArrayList<>();
        Future<?> consumer = threads.submit(() -> {
            client(key.text("secret")).watch(null, seen::add);
            return null;
        });
        await().until(() -> !seen.isEmpty());
        admin.send(HttpMethod.DELETE, "/v1/keys/" + key.text("id"), null);
        // The stream ends, the client connects again, and is refused.
        assertThatThrownBy(consumer::get).hasRootCauseInstanceOf(WayleaveException.class);
        int before = seen.size();
        admin.touch("document:secret#viewer@user:anna");
        assertThat(seen).hasSize(before);
    }
}
