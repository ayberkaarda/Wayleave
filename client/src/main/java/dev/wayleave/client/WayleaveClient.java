package dev.wayleave.client;

import dev.wayleave.client.WatchEvent.RelationshipChange;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Talks to a Wayleave service with one API key. Create it once and share it, it is safe for many threads. */
public final class WayleaveClient {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);
    /** The service shows a position every 15 seconds, so after this time the connection is dead. */
    private static final Duration SILENCE = Duration.ofSeconds(45);

    private static final Duration LONGEST_PAUSE = Duration.ofSeconds(10);

    private final URI service;
    private final String key;
    private final Duration timeout;
    private final HttpClient http;
    private final JsonMapper json = JsonMapper.builder().build();

    /** Connects with a timeout of five seconds for every call. */
    public WayleaveClient(URI service, String key) {
        this(service, key, DEFAULT_TIMEOUT);
    }

    /**
     * Connects with a timeout of your choice.
     *
     * @param service for example {@code https://wayleave.internal:8080}
     */
    public WayleaveClient(URI service, String key, Duration timeout) {
        this.service = service;
        this.key = key;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(timeout)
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
        JsonNode answer = post(
                "/v1/check",
                Map.of(
                        "resource", resource,
                        "permission", permission,
                        "subject", subject,
                        "consistency", consistency.json()));
        return new Decision(
                answer.required("allowed").booleanValue(),
                answer.required("token").stringValue());
    }

    /** Makes all changes or none, and returns the token of the new state. */
    public String write(Change... changes) {
        return post(
                        "/v1/relationships/write",
                        Map.of(
                                "changes",
                                Arrays.stream(changes).map(Change::json).toList()))
                .required("token")
                .stringValue();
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
        JsonNode page = post(path, body);
        List<String> items = new ArrayList<>();
        page.required("items").forEach(item -> items.add(item.stringValue()));
        return new Page(items, text(page, "nextCursor"));
    }

    /**
     * Passes every write to the handler, in order and without gaps, until the thread is interrupted. Connects again by
     * itself. If the handler fails, the watch ends with its exception.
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
            } catch (WayleaveException e) {
                if (e.status() >= 400 && e.status() < 500 && e.status() != 429) {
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

    private void follow(Position position, Consumer<WatchEvent> handler) throws IOException, InterruptedException {
        String query =
                position.token == null ? "" : "?after=" + URLEncoder.encode(position.token, StandardCharsets.UTF_8);
        HttpResponse<InputStream> response = http.send(
                request("/v1/watch" + query)
                        .header("Accept", "text/event-stream")
                        .build(),
                HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream stream = response.body()) {
            if (response.statusCode() != 200) {
                throw problem(response.statusCode(), stream.readAllBytes());
            }
            AtomicLong heard = new AtomicLong(System.nanoTime());
            Thread guard = Thread.ofVirtual().start(() -> closeWhenSilent(stream, heard));
            try {
                read(
                        new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8)),
                        heard,
                        position,
                        handler);
            } finally {
                guard.interrupt();
            }
        }
    }

    private static void closeWhenSilent(InputStream stream, AtomicLong heard) {
        try {
            while (System.nanoTime() - heard.get() < SILENCE.toNanos()) {
                Thread.sleep(1_000);
            }
            stream.close();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            // It is closed one way or the other, and the reader finds out.
        }
    }

    private void read(BufferedReader lines, AtomicLong heard, Position position, Consumer<WatchEvent> handler)
            throws IOException, InterruptedException {
        StringBuilder data = new StringBuilder();
        String line = lines.readLine();
        while (line != null) {
            heard.set(System.nanoTime());
            if (line.startsWith("data:")) {
                data.append(line, "data:".length(), line.length());
            } else if (line.isEmpty() && !data.isEmpty()) {
                WatchEvent event = event(parse(data.toString()));
                data.setLength(0);
                handler.accept(event);
                position.token = event.token();
                // A slow handler is not a silent connection.
                heard.set(System.nanoTime());
            }
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            line = lines.readLine();
        }
    }

    private static WatchEvent event(JsonNode event) {
        List<RelationshipChange> changes = new ArrayList<>();
        event.path("changes")
                .forEach(change -> changes.add(new RelationshipChange(
                        change.required("operation").stringValue().equals("CREATED"),
                        change.required("relationship").stringValue(),
                        time(change, "expiresAt"))));
        return new WatchEvent(
                event.required("revision").longValue(),
                event.required("token").stringValue(),
                time(event, "at"),
                event.path("schemaVersion").isNumber()
                        ? event.path("schemaVersion").intValue()
                        : null,
                List.copyOf(changes));
    }

    private static @Nullable Instant time(JsonNode json, String field) {
        String text = text(json, field);
        return text == null ? null : Instant.parse(text);
    }

    private static @Nullable String text(JsonNode json, String field) {
        JsonNode value = json.path(field);
        return value.isString() ? value.stringValue() : null;
    }

    private JsonNode post(String path, Map<String, Object> body) {
        HttpRequest request = request(path)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        try {
            HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200) {
                throw problem(response.statusCode(), response.body());
            }
            return parse(new String(response.body(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new WayleaveException("The service did not answer", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WayleaveException("Interrupted while waiting for the service", e);
        }
    }

    private JsonNode parse(String text) {
        try {
            return json.readTree(text);
        } catch (JacksonException e) {
            throw new WayleaveException("The service sent something else than JSON", e);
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
        return HttpRequest.newBuilder(service.resolve(path)).header("Authorization", "Bearer " + key);
    }
}
