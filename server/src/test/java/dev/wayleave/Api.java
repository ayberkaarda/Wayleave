package dev.wayleave;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Calls the HTTP API the way a client does. */
@TestComponent
public class Api {

    static final String DOCUMENTS = """
            type user {}
            type group { relation member: user | group#member }
            type document {
              relation owner: user
              relation viewer: user | group#member
            }
            """;

    private final MockMvcTester mvc;
    private final JsonMapper json;

    Api(MockMvc mvc, JsonMapper json) {
        this.mvc = MockMvcTester.create(mvc);
        this.json = json;
    }

    public record Response(int status, JsonNode body) {

        public Response expect(int expected) {
            if (status != expected) {
                throw new AssertionError("Expected %d but got %d: %s".formatted(expected, status, body));
            }
            return this;
        }

        public String text(String field) {
            return body.path(field).asString("");
        }

        /** Expects a problem and returns its code. */
        public String problem(int expected) {
            return expect(expected).text("code");
        }
    }

    /** A new tenant that no other test uses, called with the key of its admin. */
    public Client tenant() {
        return new Client(Migration.createTenant(Infrastructure.owner(), "tenant " + UUID.randomUUID())
                .orElseThrow());
    }

    /** A new tenant with the schema of {@link #DOCUMENTS}. */
    public Client documents() {
        Client client = tenant();
        client.schema(DOCUMENTS).expect(200);
        return client;
    }

    public Client tenantWith(String schema) {
        Client client = tenant();
        client.schema(schema).expect(200);
        return client;
    }

    public final class Client {

        private final String secret;

        private Client(String secret) {
            this.secret = secret;
        }

        public String secret() {
            return secret;
        }

        /** The same tenant with another key. */
        public Client with(String otherSecret) {
            return new Client(otherSecret);
        }

        public Response send(HttpMethod method, String path, Object body) {
            MockHttpServletRequestBuilder request = MockMvcRequestBuilders.request(method, URI.create(path));
            if (!secret.isEmpty()) {
                request.header("Authorization", "Bearer " + secret);
            }
            if (body != null) {
                request.contentType(MediaType.APPLICATION_JSON)
                        .content(body instanceof String text ? text : json.writeValueAsString(body));
            }
            MvcTestResult result = mvc.perform(request);
            if (result.getUnresolvedException() != null) {
                throw new AssertionError(result.getUnresolvedException());
            }
            byte[] content = result.getResponse().getContentAsByteArray();
            return new Response(
                    result.getResponse().getStatus(), content.length == 0 ? json.nullNode() : json.readTree(content));
        }

        public Response get(String path) {
            return send(HttpMethod.GET, path, null);
        }

        public Response schema(String source) {
            return send(HttpMethod.PUT, "/v1/schema", Map.of("source", source));
        }

        public Response write(Map<String, ?> body) {
            return send(HttpMethod.POST, "/v1/relationships/write", body);
        }

        /** Creates relationships and returns the revision. */
        public long touch(String... relationships) {
            return change("TOUCH", relationships);
        }

        public long delete(String... relationships) {
            return change("DELETE", relationships);
        }

        private long change(String operation, String... relationships) {
            return write(Map.of("changes", changes(operation, relationships)))
                    .expect(200)
                    .body()
                    .path("revision")
                    .asLong();
        }

        /** The same key used with another instance of the service. */
        public Client on(Api instance) {
            return instance.new Client(secret);
        }

        /** Changes relationships and returns the consistency token. */
        public String changed(String operation, String... relationships) {
            return write(Map.of("changes", changes(operation, relationships)))
                    .expect(200)
                    .text("token");
        }

        public Response check(String resource, String relation, String subject, Map<String, String> consistency) {
            return send(
                    HttpMethod.POST,
                    "/v1/check",
                    Map.of(
                            "resource",
                            resource,
                            "permission",
                            relation,
                            "subject",
                            subject,
                            "consistency",
                            consistency));
        }

        public Response check(String resource, String relation, String subject) {
            return send(
                    HttpMethod.POST,
                    "/v1/check",
                    Map.of("resource", resource, "permission", relation, "subject", subject));
        }

        public boolean allowed(String resource, String relation, String subject) {
            return check(resource, relation, subject)
                    .expect(200)
                    .body()
                    .required("allowed")
                    .asBoolean();
        }
    }

    public static List<Map<String, String>> changes(String operation, String... relationships) {
        return Arrays.stream(relationships)
                .map(one -> Map.of("operation", operation, "relationship", one))
                .toList();
    }
}
