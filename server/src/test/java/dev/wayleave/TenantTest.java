package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.wayleave.Api.Client;
import dev.wayleave.Api.Response;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

@IntegrationTest
class TenantTest {

    @Autowired
    Api api;

    @Autowired
    JdbcClient jdbc;

    @Test
    void tenantsSeeAndChangeNothingOfEachOther() {
        Client one = api.documents();
        Client other = api.documents();
        one.touch("document:a#viewer@group:staff#member", "group:staff#member@user:anna");
        other.touch("group:staff#member@user:ben");

        assertThat(other.allowed("document:a", "viewer", "user:anna")).isFalse();
        assertThat(one.allowed("document:a", "viewer", "user:ben")).isFalse();
        assertThat(other.get("/v1/relationships").body().path("items")).hasSize(1);
        other.delete("document:a#viewer@group:staff#member");
        assertThat(one.allowed("document:a", "viewer", "user:anna")).isTrue();

        // Not even what a schema change says about existing relationships.
        other.delete("group:staff#member@user:ben");
        other.schema("type user {}").expect(200);
        assertThat(one.get("/v1/schema").text("source")).isEqualTo(Api.DOCUMENTS);
    }

    @Test
    void aKeyDoesOnlyWhatItsRoleAllows() {
        Client admin = api.documents();
        Client reader = admin.with(newKey(admin, "READER").text("secret"));
        Client writer = admin.with(newKey(admin, "WRITER").text("secret"));

        assertThat(reader.allowed("document:a", "viewer", "user:anna")).isFalse();
        Map<String, ?> change = Map.of("changes", Api.changes("TOUCH", "document:a#viewer@user:anna"));
        assertThat(reader.write(change).problem(403)).isEqualTo("forbidden");
        writer.write(change).expect(200);
        writer.schema(Api.DOCUMENTS).expect(403);
        writer.get("/v1/keys").expect(403);
        reader.get("/v1/keys").expect(403);
    }

    @Test
    void aRevokedKeyStopsWorkingAtOnce() {
        Client admin = api.documents();
        Response created = newKey(admin, "READER");
        Client reader = admin.with(created.text("secret"));
        reader.get("/v1/schema").expect(200);

        // Nobody else can revoke it.
        api.tenant()
                .send(HttpMethod.DELETE, "/v1/keys/" + created.text("id"), null)
                .expect(404);
        reader.get("/v1/schema").expect(200);
        admin.send(HttpMethod.DELETE, "/v1/keys/" + created.text("id"), null).expect(204);
        assertThat(reader.get("/v1/schema").problem(401)).isEqualTo("unauthenticated");
    }

    @Test
    void theLastAdminKeyStaysEvenIfTwoAdminsRevokeEachOther() throws Exception {
        for (int round = 0; round < 10; round++) {
            Client one = api.tenant();
            String first = one.get("/v1/keys").body().at("/items/0/id").asString();
            assertThat(one.send(HttpMethod.DELETE, "/v1/keys/" + first, null).problem(409))
                    .isEqualTo("last_admin_key");
            Response second = newKey(one, "ADMIN");
            Client other = one.with(second.text("secret"));
            assertThat(Parallel.run(List.<Callable<Integer>>of(
                            () -> one.send(HttpMethod.DELETE, "/v1/keys/" + second.text("id"), null)
                                    .status(),
                            () -> other.send(HttpMethod.DELETE, "/v1/keys/" + first, null)
                                    .status())))
                    .containsOnlyOnce(204);
        }
    }

    @Test
    void aKeyKnowsWhatItIsGoodFor() {
        Client admin = api.tenant();
        Response reader = newKey(admin, "READER");
        JsonNode me =
                admin.with(reader.text("secret")).get("/v1/me").expect(200).body();
        assertThat(me.path("role").asString()).isEqualTo("READER");
        assertThat(me.path("keyId").asString()).isEqualTo(reader.text("id"));
        assertThat(me.path("tenant").asString()).isNotEmpty();
        admin.with("").get("/v1/me").expect(401);
    }

    @Test
    void requestsWithoutAValidKeyAreRefused() {
        Client admin = api.tenant();
        admin.with("").get("/v1/schema").expect(401);
        admin.with("wl_wrong").get("/v1/schema").expect(401);
    }

    @Test
    void theSecretIsShownOnceAndNotStored() {
        Client admin = api.tenant();
        Response created = newKey(admin, "READER");
        assertThat(admin.get("/v1/keys").body().toString())
                .contains(created.text("id"))
                .doesNotContain(created.text("secret"));
        assertThat(jdbc.sql("select a::text from api_key a where id = :id")
                        .param("id", created.text("id"))
                        .query(String.class)
                        .single())
                .doesNotContain(created.text("secret"));
    }

    @Test
    void theServiceCannotRewriteHistory() {
        Client client = api.documents();
        client.touch("document:a#viewer@user:anna", "document:a#viewer@user:ben");
        client.delete("document:a#viewer@user:anna");
        // As far as the clean-up may go: everything before the current state.
        jdbc.sql("""
                        insert into horizon (tenant_id, oldest_revision) select id, revision from tenant where revision > 1
                        on conflict (tenant_id) do update set oldest_revision = excluded.oldest_revision
                        """).update();
        for (String statement : new String[] {
            "delete from relationship",
            "update relationship set created_revision = 1",
            "update relationship set deleted_revision = 9223372036854775807",
            // Past states are out of reach, even for a new row and with the right number for the next write.
            "insert into relationship (tenant_id, created_revision, position, object_type, object_id, relation,"
                    + " subject_type, subject_id, subject_relation)"
                    + " select id, revision, 99, 'document', 'x', 'viewer', 'user', 'eve', '' from tenant where revision > 0",
            "update relationship r set deleted_revision = t.revision from tenant t"
                    + " where t.id = r.tenant_id and r.created_revision < t.revision",
            "insert into schema_version (tenant_id, version, source, created_revision, created_by)"
                    + " select tenant_id, 99, 'type user {}', 1, created_by from schema_version limit 1",
            "delete from revision",
            "insert into revision (tenant_id, revision) select id, revision + 1 from tenant",
            "insert into horizon (tenant_id, oldest_revision) select id, revision + 1 from tenant",
            "update horizon set oldest_revision = oldest_revision - 1",
            "update tenant set revision = revision + 2",
            "update schema_version set source = ''",
            "insert into tenant (name) values ('mine')"
        }) {
            assertThatThrownBy(() -> jdbc.sql(statement).update()).as(statement).isNotNull();
        }
    }

    private static Response newKey(Client admin, String role) {
        return admin.send(HttpMethod.POST, "/v1/keys", Map.of("name", role, "role", role))
                .expect(201);
    }
}
