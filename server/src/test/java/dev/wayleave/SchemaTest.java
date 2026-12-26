package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;

import dev.wayleave.Api.Client;
import dev.wayleave.Api.Response;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@IntegrationTest
class SchemaTest {

    @Autowired
    Api api;

    @Test
    void keepsVersions() {
        Client client = api.tenant();
        client.get("/v1/schema").expect(404);
        assertThat(client.schema("type user {}")
                        .expect(200)
                        .body()
                        .path("version")
                        .asInt())
                .isEqualTo(1);
        client.schema(Api.DOCUMENTS).expect(200);
        Response current = client.get("/v1/schema").expect(200);
        assertThat(current.body().path("version").asInt()).isEqualTo(2);
        assertThat(current.text("source")).isEqualTo(Api.DOCUMENTS);
    }

    @Test
    void namesEveryProblemOfAnInvalidSchema() {
        Client client = api.documents();
        Response refused = client.schema("type user {}\ntype page { relation viewer: person | user#x }");
        assertThat(refused.problem(422)).isEqualTo("invalid_schema");
        assertThat(refused.body().path("problems")).hasSize(2);
        assertThat(refused.body().at("/problems/0/line").asInt()).isEqualTo(2);
        assertThat(client.get("/v1/schema").text("source")).isEqualTo(Api.DOCUMENTS);
    }

    @Test
    void refusesASchemaThatExistingRelationshipsDoNotFit() {
        Client client = api.documents();
        client.touch("document:a#viewer@group:staff#member");
        String withoutGroups = "type user {} type document { relation viewer: user }";
        Response refused = client.schema(withoutGroups);
        assertThat(refused.problem(409)).isEqualTo("schema_in_use");
        assertThat(refused.text("detail")).contains("document:a#viewer@group:staff#member");

        client.delete("document:a#viewer@group:staff#member");
        client.schema(withoutGroups).expect(200);
    }
}
