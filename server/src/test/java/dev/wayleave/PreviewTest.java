package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.wayleave.Api.Client;
import dev.wayleave.Api.Response;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

@IntegrationTest
class PreviewTest {

    private static final String OPEN = """
            type user {}
            type document { relation viewer: user  relation banned: user  permission view = viewer }
            """;
    private static final String STRICT = OPEN.replace("view = viewer", "view = viewer - banned");

    @Autowired
    Api api;

    private static Map<String, String> sample(String resource, String permission, String subject) {
        return Map.of("resource", resource, "permission", permission, "subject", subject);
    }

    private static Response preview(Client client, String source, List<Map<String, String>> checks) {
        return client.send(HttpMethod.POST, "/v1/schema/preview", Map.of("source", source, "checks", checks));
    }

    private static List<String> answers(JsonNode compared) {
        return List.of(
                compared.at("/before/answer").asString(),
                compared.at("/after/answer").asString());
    }

    @Test
    void showsWhichAnswersWouldChangeAndWhy() {
        Client client = api.tenant();
        client.schema(OPEN).expect(200);
        client.touch("document:a#viewer@user:anna", "document:a#banned@user:anna", "document:a#viewer@user:ben");
        Response preview = preview(
                        client,
                        STRICT,
                        List.of(
                                sample("document:a", "view", "user:anna"),
                                sample("document:a", "view", "user:ben"),
                                sample("document:a", "view", "user:eve")))
                .expect(200);
        assertThat(preview.body().path("version").asInt()).isEqualTo(1);
        assertThat(preview.body().path("misfits")).isEmpty();
        assertThat(preview.body().path("changed").asInt()).isEqualTo(1);
        JsonNode anna = preview.body().at("/checks/0");
        assertThat(answers(anna)).containsExactly("ALLOWED", "DENIED");
        assertThat(anna.path("changed").asBoolean()).isTrue();
        assertThat(anna.at("/after/explanation/rule").asString()).isEqualTo("viewer - banned");
        JsonNode ben = preview.body().at("/checks/1");
        assertThat(answers(ben)).containsExactly("ALLOWED", "ALLOWED");
        assertThat(ben.at("/after/explanation").isNull()).isTrue();
        assertThat(answers(preview.body().at("/checks/2"))).containsExactly("DENIED", "DENIED");

        // Only a preview: neither the schema nor what is kept in memory has changed.
        assertThat(client.get("/v1/schema").body().path("version").asInt()).isEqualTo(1);
        assertThat(client.allowed("document:a", "view", "user:anna")).isTrue();
        client.schema(STRICT).expect(200);
        assertThat(client.allowed("document:a", "view", "user:anna")).isFalse();
    }

    @Test
    void anErrorIsAnAnswerThatCanChange() {
        Client client = api.tenant();
        List<Map<String, String>> checks = List.of(sample("document:a", "view", "user:anna"));
        JsonNode first = preview(client, OPEN, checks).expect(200).body();
        assertThat(first.path("version").asInt()).isZero();
        assertThat(answers(first.at("/checks/0"))).containsExactly("ERROR", "DENIED");
        client.schema(OPEN).expect(200);
        JsonNode gone = preview(client, OPEN.replace("permission view", "permission read"), checks)
                .expect(200)
                .body();
        assertThat(answers(gone.at("/checks/0"))).containsExactly("DENIED", "ERROR");
        assertThat(gone.at("/checks/0/after/problem").asString()).contains("view");
        assertThat(gone.path("changed").asInt()).isEqualTo(1);
    }

    @Test
    void namesWhatDoesNotFitAndAsksNothingThen() {
        Client client = api.tenant();
        client.schema(OPEN).expect(200);
        client.touch("document:a#banned@user:anna");
        JsonNode preview = preview(
                        client,
                        "type user {} type document { relation viewer: user  permission view = viewer }",
                        List.of(sample("document:a", "view", "user:anna")))
                .expect(200)
                .body();
        assertThat(preview.path("misfits")).hasSize(1);
        assertThat(preview.at("/misfits/0").asString()).contains("document:a#banned@user:anna");
        assertThat(preview.path("checks")).isEmpty();
    }

    /** Each misfit names all that the relation accepts, so many of them would fill the memory. */
    @Test
    void namesOnlySomeOfManyMisfits() {
        Client client = api.tenant();
        List<String> relations = IntStream.range(0, 60).mapToObj(i -> "r" + i).toList();
        String members = "{ relation " + String.join(": user relation ", relations) + ": user }";
        client.schema("type user {} type document " + members + " type folder " + members)
                .expect(200);
        client.touch(relations.stream()
                .flatMap(
                        relation -> Stream.of("document", "folder").map(type -> type + ":a#" + relation + "@user:anna"))
                .toArray(String[]::new));
        String other = "type user {} type document { relation viewer: user }";
        assertThat(preview(client, other, List.of()).expect(200).body().path("misfits"))
                .hasSize(100);
        assertThat(client.schema(other).problem(409)).isEqualTo("schema_in_use");
    }

    /** It is only waiting to be deleted, and putting the schema in force would not mind it. */
    @Test
    void whatHasExpiredDoesNotCount() {
        Client client = api.tenant();
        client.schema(OPEN).expect(200);
        Instant end = Instant.now().plusMillis(400);
        client.write(Map.of(
                        "changes",
                        List.of(Map.of(
                                "operation", "TOUCH",
                                "relationship", "document:a#banned@user:anna",
                                "expiresAt", end.toString()))))
                .expect(200);
        await().until(() -> Instant.now().isAfter(end.plusMillis(20)));
        assertThat(preview(client, OPEN.replace("relation banned: user", ""), List.of())
                        .expect(200)
                        .body()
                        .path("misfits"))
                .isEmpty();
    }

    /** What is in memory can answer deeper questions than one check may ask. That is no difference of the schemas. */
    @Test
    void theSameSchemaNeverShowsAChange() {
        Client client = api.tenant();
        String nested = "type user {} type folder { relation parent: folder  relation viewer: user"
                + "  permission view = viewer + parent->view }";
        client.schema(nested).expect(200);
        client.touch("folder:f0#viewer@user:anna");
        client.touch(IntStream.rangeClosed(1, 40)
                .mapToObj(i -> "folder:f" + i + "#parent@folder:f" + (i - 1))
                .toArray(String[]::new));
        assertThat(client.allowed("folder:f20", "view", "user:anna")).isTrue();
        JsonNode preview = preview(
                        client,
                        nested,
                        List.of(sample("folder:f20", "view", "user:anna"), sample("folder:f40", "view", "user:anna")))
                .expect(200)
                .body();
        assertThat(answers(preview.at("/checks/0"))).containsExactly("ALLOWED", "ALLOWED");
        assertThat(answers(preview.at("/checks/1"))).containsExactly("ERROR", "ERROR");
        assertThat(preview.path("changed").asInt()).isZero();
    }

    @Test
    void refusesWhatItCannotCompare() {
        Client client = api.documents();
        Map<String, String> one = sample("document:a", "viewer", "user:anna");
        assertThat(preview(client, "type user { nonsense }", List.of(one)).problem(422))
                .isEqualTo("invalid_schema");
        assertThat(preview(client, Api.DOCUMENTS, new ArrayList<>(Collections.nCopies(51, one)))
                        .problem(400))
                .isEqualTo("invalid_request");
        for (String role : List.of("READER", "WRITER")) {
            String secret = client.send(HttpMethod.POST, "/v1/keys", Map.of("name", role, "role", role))
                    .expect(201)
                    .text("secret");
            assertThat(preview(client.with(secret), Api.DOCUMENTS, List.of(one)).problem(403))
                    .isEqualTo("forbidden");
            assertThat(client.with(secret).get("/v1/schema/versions").problem(403))
                    .isEqualTo("forbidden");
        }
    }

    /** Between the preview and the change, somebody else may have been faster. */
    @Test
    void replacesOnlyTheVersionThatWasExpected() {
        Client client = api.tenant();
        assertThat(client.send(HttpMethod.PUT, "/v1/schema", Map.of("source", OPEN, "expectedVersion", 1))
                        .problem(409))
                .isEqualTo("schema_changed");
        client.send(HttpMethod.PUT, "/v1/schema", Map.of("source", OPEN, "expectedVersion", 0))
                .expect(200);
        client.schema(STRICT).expect(200);
        assertThat(client.send(HttpMethod.PUT, "/v1/schema", Map.of("source", OPEN, "expectedVersion", 1))
                        .problem(409))
                .isEqualTo("schema_changed");
        assertThat(client.get("/v1/schema").text("source")).isEqualTo(STRICT);
        client.send(HttpMethod.PUT, "/v1/schema", Map.of("source", OPEN, "expectedVersion", 2))
                .expect(200);
    }

    @Test
    void showsAllVersionsPageByPage() {
        Client client = api.tenant();
        assertThat(client.get("/v1/schema/versions").expect(200).body().path("items"))
                .isEmpty();
        for (String source : List.of(OPEN, STRICT, OPEN)) {
            client.schema(source).expect(200);
        }
        JsonNode first = client.get("/v1/schema/versions?limit=2").expect(200).body();
        assertThat(first.at("/items/0/version").asInt()).isEqualTo(3);
        assertThat(first.at("/items/1/source").asString()).isEqualTo(STRICT);
        assertThat(first.at("/items/0/createdBy").asString()).startsWith("key_");
        JsonNode rest = client.get("/v1/schema/versions?limit=2&cursor="
                        + first.path("nextCursor").asInt())
                .expect(200)
                .body();
        assertThat(rest.path("items")).hasSize(1);
        assertThat(rest.path("nextCursor").isNull()).isTrue();
        assertThat(api.tenant().get("/v1/schema/versions").expect(200).body().path("items"))
                .isEmpty();
    }
}
