package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import dev.wayleave.Api.Client;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.JsonNode;

@IntegrationTest
class AuditTest {

    @Autowired
    Api api;

    @Autowired
    DataSource service;

    /** Newest first. */
    private static List<String> entries(Client client, String query) {
        List<String> entries = new ArrayList<>();
        for (JsonNode entry :
                client.get("/v1/audit?limit=200" + query).expect(200).body().path("items")) {
            entries.add(String.join(
                    " ",
                    entry.path("actorName").asString(entry.path("actor").asString()),
                    entry.path("action").asString(),
                    entry.path("relationship").asString(entry.path("detail").asString(""))));
        }
        return entries;
    }

    private static JsonNode key(Client admin, String name, String role) {
        return admin.send(HttpMethod.POST, "/v1/keys", Map.of("name", name, "role", role))
                .expect(201)
                .body();
    }

    @Test
    void saysWhoChangedWhat() {
        Client admin = api.documents();
        JsonNode key = key(admin, "billing", "WRITER");
        Client billing = admin.with(key.path("secret").asString());
        billing.touch("document:a#viewer@user:anna");
        admin.delete("document:a#viewer@user:anna");
        // Neither of these changes anything.
        admin.delete("document:a#viewer@user:anna");
        billing.write(Map.of(
                        "changes", Api.changes("TOUCH", "document:b#viewer@user:anna"),
                        "preconditions", List.of(Map.of("exists", true, "relationship", "document:x#viewer@user:x"))))
                .expect(409);
        String id = key.path("id").asString();
        admin.send(HttpMethod.DELETE, "/v1/keys/" + id, null).expect(204);

        assertThat(entries(admin, ""))
                .containsExactly(
                        "first key KEY_REVOKED " + id + " WRITER",
                        "first key RELATIONSHIP_DELETED document:a#viewer@user:anna",
                        "billing RELATIONSHIP_CREATED document:a#viewer@user:anna",
                        "first key KEY_CREATED " + id + " WRITER",
                        "first key SCHEMA_ACTIVATED version 1",
                        "operator KEY_CREATED " + firstKey(admin) + " ADMIN");
    }

    private static String firstKey(Client admin) {
        return admin.get("/v1/keys").expect(200).body().at("/items/0/id").asString();
    }

    @Test
    void showsAnEndAndWhoChangedIt() {
        Client admin = api.documents();
        admin.touch("document:a#viewer@user:anna");
        Instant end = Instant.now().plusMillis(800);
        admin.write(Map.of(
                        "changes",
                        List.of(Map.of(
                                "operation", "TOUCH",
                                "relationship", "document:a#viewer@user:anna",
                                "expiresAt", end.toString()))))
                .expect(200);
        await().atMost(Duration.ofSeconds(20))
                .until(() -> !entries(admin, "&action=RELATIONSHIP_EXPIRED").isEmpty());
        assertThat(entries(admin, "&resource=document:a"))
                .containsExactly(
                        "expiry RELATIONSHIP_EXPIRED document:a#viewer@user:anna",
                        "first key RELATIONSHIP_CREATED document:a#viewer@user:anna",
                        "first key RELATIONSHIP_DELETED document:a#viewer@user:anna",
                        "first key RELATIONSHIP_CREATED document:a#viewer@user:anna");
    }

    @Test
    void findsByObjectSubjectAndKey() {
        Client admin = api.documents();
        JsonNode key = key(admin, "billing", "WRITER");
        admin.with(key.path("secret").asString()).touch("document:b#viewer@group:staff#member");
        admin.touch("document:a#viewer@user:anna", "document:a#owner@user:ben");
        assertThat(entries(admin, "&resource=document:a")).hasSize(2);
        assertThat(entries(admin, "&subject=user:anna")).hasSize(1);
        assertThat(entries(admin, "&subject=group:staff%23member")).hasSize(1);
        assertThat(entries(admin, "&actor=" + key.path("id").asString())).hasSize(1);
        assertThat(entries(admin, "&resource=document:a&subject=user:ben&action=RELATIONSHIP_CREATED"))
                .hasSize(1);
        assertThat(entries(admin, "&action=SCHEMA_ACTIVATED")).hasSize(1);
        assertThat(entries(admin, "&resource=document:")).isEmpty();
        admin.get("/v1/audit?action=NOTHING").expect(400);
        admin.get("/v1/audit?cursor=1").expect(400);
        admin.get("/v1/audit?resource=%00").expect(400);
        admin.get("/v1/relationships?objectId=%00").expect(400);

        List<String> all = new ArrayList<>();
        String cursor = "";
        do {
            JsonNode page = admin.get("/v1/audit?limit=2" + cursor).expect(200).body();
            page.path("items").forEach(entry -> all.add(entry.path("id").asString()));
            cursor = page.path("nextCursor").isNull()
                    ? ""
                    : "&cursor=" + page.path("nextCursor").asString();
        } while (!cursor.isEmpty());
        assertThat(all).hasSize(entries(admin, "").size()).doesNotHaveDuplicates();
    }

    @Test
    void isOnlyForAdminsOfTheTenant() {
        Client admin = api.documents();
        admin.touch("document:a#viewer@user:anna");
        for (String role : List.of("READER", "WRITER")) {
            Client other = admin.with(key(admin, role, role).path("secret").asString());
            assertThat(other.get("/v1/audit").problem(403)).isEqualTo("forbidden");
        }
        assertThat(entries(api.documents(), "&resource=document:a")).isEmpty();
    }

    /** Not even whoever takes over the service can hide something. */
    @Test
    void nobodyCanChangeTheLog() {
        api.documents().touch("document:a#viewer@user:anna");
        Map<String, String> owner = Infrastructure.owner();
        JdbcClient asOwner = JdbcClient.create(new DriverManagerDataSource(
                owner.get("WAYLEAVE_DB_URL"), owner.get("WAYLEAVE_DB_OWNER"), owner.get("WAYLEAVE_DB_OWNER_PASSWORD")));
        for (String change : List.of(
                "update audit_log set actor = 'operator'",
                "delete from audit_log",
                "truncate audit_log",
                "insert into audit_log (tenant_id, actor, action) select id, 'expiry', 'KEY_REVOKED' from tenant")) {
            assertThatThrownBy(() -> JdbcClient.create(service).sql(change).update())
                    .as(change)
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("permission denied");
            if (!change.startsWith("insert")) {
                assertThatThrownBy(() -> asOwner.sql(change).update())
                        .as(change)
                        .hasMessageContaining("append-only");
            }
        }
        assertThatThrownBy(() -> JdbcClient.create(service)
                        .sql("update api_key set revoked_at = null")
                        .update())
                .hasMessageContaining("only be revoked");
        // A way to change something that forgets to say who it is for does not work at all.
        assertThatThrownBy(() -> JdbcClient.create(service)
                        .sql("update api_key set revoked_at = now() where revoked_at is null")
                        .update())
                .hasMessageContaining("nobody said who");
    }
}
