package dev.wayleave.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.wayleave.client.spring.WayleaveAuthorization;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;

/** What the library does if something else than a healthy service answers. Never "allowed", and never for ever. */
@Timeout(30)
class OddServiceTest {

    private static final Duration SHORT = Duration.ofMillis(500);
    private static final String POSITION = """
            event:position
            data:{"revision":1,"token":"wt_1"}

            """;
    private static final String WRITE = """
            event:write
            data:{"revision":2,"token":"wt_2","at":"2026-01-01T00:00:00Z","changes":[]}

            """;

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(threads);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        threads.shutdownNow();
    }

    private void answers(int status, String type, String body, boolean stall) {
        server.createContext("/", exchange -> {
            paths.add(exchange.getRequestURI().toString());
            exchange.getResponseHeaders().add("Content-Type", type);
            exchange.sendResponseHeaders(status, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
                out.flush();
                if (stall) {
                    Thread.sleep(60_000);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    private WayleaveClient client(String path) {
        return new WayleaveClient(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path), "key", SHORT);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "{}",
                "null",
                "[]",
                "true",
                "{\"allowed\":true}",
                "{\"allowed\":\"true\",\"token\":\"t\"}",
                "{\"allowed\":1,\"token\":\"t\"}",
                "<html>Sign in</html>"
            })
    void anOddAnswerIsNoAnswer(String body) {
        answers(200, "application/json", body, false);
        assertThatThrownBy(() -> client("").check("document:a", "view", "user:anna"))
                .isInstanceOfSatisfying(
                        WayleaveException.class, e -> assertThat(e.code()).isEqualTo("unexpected_response"));
    }

    @Test
    void theTimeoutIsForTheWholeAnswer() {
        answers(200, "application/json", "{\"allowed\":", true);
        long begin = System.nanoTime();
        assertThatThrownBy(() -> client("").check("document:a", "view", "user:anna"))
                .isInstanceOfSatisfying(
                        WayleaveException.class, e -> assertThat(e.status()).isZero());
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void aWatchTriesAgainIfNobodySpeaks() throws Exception {
        try (ServerSocket silent = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            WayleaveClient client =
                    new WayleaveClient(URI.create("http://127.0.0.1:" + silent.getLocalPort()), "key", SHORT);
            Future<?> watch = threads.submit(() -> {
                client.watch(null, event -> {});
                return null;
            });
            silent.accept();
            silent.accept();
            watch.cancel(true);
        }
    }

    @Test
    void aWatchEndsIfTheAnswerIsNoStream() {
        answers(200, "text/html", "<html>Sign in</html>", false);
        assertThatThrownBy(() -> client("").watch(null, event -> {}))
                .isInstanceOfSatisfying(
                        WayleaveException.class, e -> assertThat(e.code()).isEqualTo("unexpected_response"));
    }

    @Test
    void aWatchEndsIfItIsSentElsewhere() {
        answers(302, "text/plain", "", false);
        assertThatThrownBy(() -> client("").watch(null, event -> {}))
                .isInstanceOfSatisfying(
                        WayleaveException.class, e -> assertThat(e.status()).isEqualTo(302));
    }

    @Test
    void aWatchEndsWithTheFailureOfItsHandler() {
        answers(200, "text/event-stream", POSITION + WRITE, true);
        // What a client throws inside of the handler for a short outage.
        WayleaveException failure = new WayleaveException(503, "busy", "Busy");
        List<String> tokens = new CopyOnWriteArrayList<>();
        assertThatThrownBy(() -> client("").watch(null, event -> {
                    tokens.add(event.token());
                    if (event.at() != null) {
                        throw failure;
                    }
                }))
                .isSameAs(failure);
        assertThat(tokens).containsExactly("wt_1", "wt_2");
    }

    @Test
    void anUnknownOperationIsNotADeletion() {
        answers(
                200,
                "text/event-stream",
                WRITE.replace("[]", "[{\"operation\":\"RENAMED\",\"relationship\":\"a:b#c@d:e\"}]"),
                true);
        assertThatThrownBy(() -> client("").watch(null, event -> {}))
                .isInstanceOfSatisfying(
                        WayleaveException.class, e -> assertThat(e.code()).isEqualTo("unexpected_response"));
    }

    @Test
    void thePathOfTheServiceIsKept() {
        answers(200, "application/json", "{\"allowed\":true,\"token\":\"t\"}", false);
        assertThat(client("/wayleave/").check("document:a", "view", "user:anna").allowed())
                .isTrue();
        assertThat(paths).containsExactly("/wayleave/v1/check");
    }

    @Test
    void anAddressOrKeyThatCannotBeRightIsRefusedWithoutShowingTheKey() {
        for (String address : List.of("localhost:8080", "/v1", "http://a?x=1", "http://a#b")) {
            assertThatThrownBy(() -> new WayleaveClient(URI.create(address), "key"))
                    .as(address)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new WayleaveClient(URI.create("http://a"), "secret\n"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("secret");
    }

    /** All of these would be "allowed" in a rule that is turned around. */
    @Test
    void whoOrWhatIsMissingIsNotANo() {
        answers(200, "application/json", "{\"allowed\":false,\"token\":\"t\"}", false);
        WayleaveAuthorization wayleave = new WayleaveAuthorization(client(""));
        var anna = UsernamePasswordAuthenticationToken.authenticated("anna", null, AuthorityUtils.NO_AUTHORITIES);
        var nobody =
                new AnonymousAuthenticationToken("key", "anonymous", AuthorityUtils.createAuthorityList("ANONYMOUS"));
        assertThat(wayleave.hasPermission(anna, "a", "document", "view")).isFalse();
        assertThatThrownBy(() -> wayleave.hasPermission(anna, null, "document", "view"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> wayleave.hasPermission(anna, null, "view")).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> wayleave.hasPermission(nobody, "a", "document", "view"))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(paths).hasSize(1);
    }
}
