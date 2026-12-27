package dev.wayleave.client;

import dev.wayleave.client.WatchEvent.RelationshipChange;
import java.io.BufferedReader;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Talks to a Wayleave service with one API key. Create it once and share it, it is safe for many threads. */
public final class WayleaveClient {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);
    /** The service shows a position every 15 seconds, so after this time the connection is dead. */
    private static final Duration SILENCE = Duration.ofSeconds(45);

    private static final Pattern HEADER = Pattern.compile("[\\x21-\\x7e]+");
    private static final String UNEXPECTED = "unexpected_response";
    private static final int OK = 200;
    private static final int TOO_MANY_REQUESTS = 429;
    private static final int SERVER_ERROR = 500;
    private static final Duration LONGEST_PAUSE = Duration.ofSeconds(10);

    private final String service;
    private final String key;
    private final Duration timeout;
    private final HttpClient http;
    private final JsonMapper json = JsonMapper.builder()
            // With two answers in one nobody knows which one is meant.
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .build();

    /** Connects with a timeout of five seconds for every call. */
    public WayleaveClient(URI service, String key) {
        this(service, key, DEFAULT_TIMEOUT);
    }

    /**
     * Connects with a timeout of your choice.
     *
     * @param service for example {@code https://wayleave.internal:8080}, with a path if the service is behind one
     * @param timeout for a whole call, from connecting to the end of the answer
     */
    public WayleaveClient(URI service, String key, Duration timeout) {
        if (service.getHost() == null || service.getRawQuery() != null || service.getRawFragment() != null) {
            throw new IllegalArgumentException("Not the address of a service: " + service);
        }
        if (!HEADER.matcher(key).matches()) {
            // Not with the key in the message, because messages end up in logs.
            throw new IllegalArgumentException("The API key is empty or has characters that no key has");
        }
        this.service = service.toString().replaceFirst("/+$", "");
        this.key = key;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(timeout)
                // The key is only for this service.
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * Whether a subject has a permission.
     *
     * @param token names the state that the answer is about
     */
    public record Decision(boolean allowed, String token) {}

    /**
     * A part of a list.
     *
     * @param nextCursor null on the last page. A page can have fewer items than asked for without being the last.
     */
    public record Page(List<String> items, @Nullable String nextCursor) {}

    /** Asks about the latest state. */
    public Decision check(String resource, String permission, String subject) {
        return check(resource, permission, subject, Consistency.full());
    }

    public Decision check(String resource, String permission, String subject, Consistency consistency) {
        return post(
                "/v1/check",
                Map.of(
                        "resource", resource,
                        "permission", permission,
                        "subject", subject,
                        "consistency", consistency.json()),
                answer -> new Decision(bool(answer, "allowed"), string(answer, "token")));
    }

    /** Makes all changes or none, and returns the token of the new state. */
    public String write(Change... changes) {
        return post(
                "/v1/relationships/write",
                Map.of("changes", Arrays.stream(changes).map(Change::json).toList()),
                answer -> string(answer, "token"));
    }

    /** The objects of a type that the subject has the permission on. {@code cursor} is null for the first page. */
    public Page listResources(String type, String permission, String subject, @Nullable String cursor) {
        return page("/v1/list-resources", Map.of("type", type, "permission", permission, "subject", subject), cursor);
    }

    /** The objects of a type, for example users, that have the permission on the resource. */
    public Page listSubjects(String resource, String permission, String type, @Nullable String cursor) {
        return page("/v1/list-subjects", Map.of("resource", resource, "permission", permission, "type", type), cursor);
    }

    private Page page(String path, Map<String, Object> question, @Nullable String cursor) {
        Map<String, Object> body = new LinkedHashMap<>(question);
        if (cursor != null) {
            body.put("cursor", cursor);
        }
        return post(path, body, page -> {
            List<String> items = new ArrayList<>();
            for (JsonNode item : array(page, "items")) {
                if (!item.isString()) {
                    throw new IllegalArgumentException("An item is not a text");
                }
                items.add(item.stringValue());
            }
            return new Page(items, text(page, "nextCursor"));
        });
    }

    /**
     * Passes every write to the handler, in order and without gaps, until the thread is interrupted. Connects again by
     * itself. If the handler fails, the watch ends with its exception.
     *
     * <p>The first event names the position where the watch starts and has no changes. Without a token, writes before that
     * event are not shown, also if it takes several attempts to connect.
     *
     * @param after the token of the last event that was handled, or null to start now
     * @throws WayleaveException if it makes no sense to go on. With the code {@code position_expired} the token is too
     *     old: read the relationships again and start from there.
     * @throws InterruptedException if the thread was interrupted
     */
    public void watch(@Nullable String after, Consumer<WatchEvent> handler) throws InterruptedException {
        Position position = new Position(after);
        long pause = 100;
        while (true) {
            String before = position.token;
            try {
                follow(position, handler);
            } catch (HandlerFailed e) {
                throw e.failure;
            } catch (WayleaveException e) {
                if (e.status() != TOO_MANY_REQUESTS && e.status() < SERVER_ERROR) {
                    throw e;
                }
            } catch (IOException e) {
                // The connection is gone. Go on from the last position.
            }
            boolean progress = position.token != null && !position.token.equals(before);
            pause = progress ? 100 : Math.min(2 * pause, LONGEST_PAUSE.toMillis());
            Thread.sleep(pause);
        }
    }

    private static final class Position {
        private @Nullable String token;

        Position(@Nullable String token) {
            this.token = token;
        }
    }

    /** Keeps what the handler throws apart from failures of the connection, which are tried again. */
    private static final class HandlerFailed extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final RuntimeException failure;

        HandlerFailed(RuntimeException failure) {
            super(failure);
            this.failure = failure;
        }
    }

    /** Closes a stream that says nothing for too long. A handler may take as long as it wants, and so may a long event. */
    private static final class Guard extends FilterInputStream {

        private volatile long heard = System.nanoTime();
        private volatile boolean handling;

        Guard(InputStream stream) {
            super(stream);
        }

        @Override
        public int read() throws IOException {
            int one = super.read();
            heard();
            return one;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int count = super.read(buffer, offset, length);
            heard();
            return count;
        }

        void run() {
            try {
                while (handling || System.nanoTime() - heard < SILENCE.toNanos()) {
                    Thread.sleep(1_000);
                }
                close();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                // It is closed one way or the other, and the reader finds out.
            }
        }

        void heard() {
            heard = System.nanoTime();
        }

        void handle(Consumer<WatchEvent> handler, WatchEvent event) {
            handling = true;
            try {
                handler.accept(event);
            } catch (RuntimeException e) {
                throw new HandlerFailed(e);
            } finally {
                heard();
                handling = false;
            }
        }
    }

    private void follow(Position position, Consumer<WatchEvent> handler) throws IOException, InterruptedException {
        String query =
                position.token == null ? "" : "?after=" + URLEncoder.encode(position.token, StandardCharsets.UTF_8);
        HttpResponse<InputStream> response = send(
                request("/v1/watch" + query)
                        .header("Accept", "text/event-stream")
                        .build(),
                HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream stream = response.body()) {
            Guard guard = new Guard(stream);
            Thread guarding = Thread.ofVirtual().start(guard::run);
            try {
                if (response.statusCode() != OK) {
                    throw problem(response.statusCode(), whatArrived(guard));
                }
                String type = response.headers().firstValue("Content-Type").orElse("");
                if (!type.startsWith("text/event-stream")) {
                    throw new WayleaveException(OK, UNEXPECTED, "Not a stream of events but " + type);
                }
                read(
                        new BufferedReader(new InputStreamReader(guard, StandardCharsets.UTF_8)),
                        guard,
                        position,
                        handler);
            } finally {
                guarding.interrupt();
            }
        }
    }

    /** The status says what to do, even if the explanation is cut off. */
    private static byte[] whatArrived(InputStream body) {
        try {
            return body.readAllBytes();
        } catch (IOException e) {
            return new byte[0];
        }
    }

    private void read(BufferedReader lines, Guard guard, Position position, Consumer<WatchEvent> handler)
            throws IOException, InterruptedException {
        String name = "";
        StringBuilder data = new StringBuilder();
        String line = lines.readLine();
        while (line != null) {
            if (line.startsWith("event:")) {
                name = line.substring("event:".length()).strip();
            } else if (line.startsWith("data:")) {
                data.append(line, "data:".length(), line.length());
            } else if (line.isEmpty()) {
                // Others may come with a later version of the service.
                boolean write = name.equals("write");
                if (write || name.equals("position")) {
                    WatchEvent event = decode(data.toString(), json -> event(json, write));
                    guard.handle(handler, event);
                    position.token = event.token();
                }
                name = "";
                data.setLength(0);
            }
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            line = lines.readLine();
        }
    }

    private static WatchEvent event(JsonNode event, boolean write) {
        List<RelationshipChange> changes = new ArrayList<>();
        if (write) {
            for (JsonNode change : array(event, "changes")) {
                changes.add(new RelationshipChange(
                        created(string(change, "operation")),
                        string(change, "relationship"),
                        time(change, "expiresAt")));
            }
        }
        return new WatchEvent(
                number(event, "revision"),
                string(event, "token"),
                write ? Instant.parse(string(event, "at")) : null,
                event.path("schemaVersion").isNumber()
                        ? event.path("schemaVersion").intValue()
                        : null,
                List.copyOf(changes));
    }

    private static boolean created(String operation) {
        return switch (operation) {
            case "CREATED" -> true;
            case "DELETED" -> false;
            default -> throw new IllegalArgumentException("Unknown operation " + operation);
        };
    }

    private static @Nullable Instant time(JsonNode json, String field) {
        String text = text(json, field);
        return text == null ? null : Instant.parse(text);
    }

    /** Null only if there is no value. Something else than a text must not look like that. */
    private static @Nullable String text(JsonNode json, String field) {
        JsonNode value = json.path(field);
        return value.isMissingNode() || value.isNull() ? null : string(json, field);
    }

    private static String string(JsonNode json, String field) {
        return typed(json, field, JsonNode::isString).stringValue();
    }

    private static boolean bool(JsonNode json, String field) {
        return typed(json, field, JsonNode::isBoolean).booleanValue();
    }

    private static long number(JsonNode json, String field) {
        return typed(json, field, JsonNode::canConvertToLong).longValue();
    }

    private static JsonNode array(JsonNode json, String field) {
        return typed(json, field, JsonNode::isArray);
    }

    /** Jackson takes null for an empty list and for a missing text. Here it is a mistake. */
    private static JsonNode typed(JsonNode json, String field, Predicate<JsonNode> isRight) {
        JsonNode value = json.path(field);
        if (!isRight.test(value)) {
            throw new IllegalArgumentException("The field " + field + " is missing or has another type");
        }
        return value;
    }

    private <T> T post(String path, Map<String, Object> body, Function<JsonNode, T> answer) {
        HttpRequest request = request(path)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        try {
            HttpResponse<byte[]> response = send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != OK) {
                throw problem(response.statusCode(), response.body());
            }
            return decode(new String(response.body(), StandardCharsets.UTF_8), answer);
        } catch (IOException e) {
            throw new WayleaveException("The service did not answer", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WayleaveException("Interrupted while waiting for the service", e);
        }
    }

    /**
     * Waits until the body handler is done. The timeout of {@link HttpRequest} is not used, because it depends on the
     * Java version whether that one ends with the headers.
     */
    private <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {
        CompletableFuture<HttpResponse<T>> response = http.sendAsync(request, handler);
        try {
            return response.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (ExecutionException e) {
            throw new IOException(e.getCause());
        } catch (TimeoutException e) {
            throw new IOException("No answer within " + timeout, e);
        } finally {
            // Does nothing if the response is there.
            response.cancel(true);
        }
    }

    /** Anything that is not exactly what the service says is no answer. */
    private <T> T decode(String text, Function<JsonNode, T> reader) {
        try {
            return reader.apply(json.readTree(text));
        } catch (JacksonException | IllegalArgumentException | DateTimeException e) {
            throw new WayleaveException(OK, UNEXPECTED, "The answer does not come from the service: " + e.getMessage());
        }
    }

    private WayleaveException problem(int status, byte[] body) {
        String code = "error";
        String detail = "The service answered with status " + status;
        try {
            JsonNode problem = json.readTree(body);
            code = problem.path("code").asString(code);
            detail = problem.path("detail").asString(detail);
        } catch (JacksonException e) {
            // Not from the service itself, but for example from a proxy.
        }
        return new WayleaveException(status, code, detail);
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(service + path)).header("Authorization", "Bearer " + key);
    }
}
