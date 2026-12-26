package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;

import dev.wayleave.Api.Client;
import dev.wayleave.Api.Response;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

@IntegrationTest
class PermissionTest {

    private static final String FILES = """
            type user {}
            type group { relation member: user | group#member }
            type folder {
              relation parent: folder
              relation viewer: user | group#member
              permission view = viewer + parent->view
            }
            type file {
              relation parent: folder
              relation banned: user
              permission view = parent->view - banned
            }
            """;

    @Autowired
    Api api;

    private Client files() {
        Client client = api.tenant();
        client.schema(FILES).expect(200);
        client.touch(
                "file:plan#parent@folder:q1",
                "folder:q1#parent@folder:all",
                "folder:all#viewer@group:staff#member",
                "group:staff#member@user:anna",
                "group:staff#member@user:ben",
                "file:plan#banned@user:ben");
        return client;
    }

    @Test
    void inheritsFromParentsExceptForWhoIsBanned() {
        Client client = files();
        Response anna = client.check("file:plan", "view", "user:anna").expect(200);
        assertThat(anna.body().path("allowed").asBoolean()).isTrue();
        assertThat(anna.body().at("/explanation/rule").asString()).isEqualTo("parent->view - banned");
        assertThat(anna.body().at("/explanation/because/0/path/0").asString()).isEqualTo("file:plan#parent@folder:q1");

        Response ben = client.check("file:plan", "view", "user:ben").expect(200);
        assertThat(ben.body().path("allowed").asBoolean()).isFalse();
        assertThat(ben.body().at("/explanation/because/0/path/0").asString()).isEqualTo("file:plan#banned@user:ben");

        // The folder does not know about the ban, and moving the file ends the access.
        assertThat(client.allowed("folder:q1", "view", "user:ben")).isTrue();
        client.delete("file:plan#parent@folder:q1");
        assertThat(client.allowed("file:plan", "view", "user:anna")).isFalse();
    }

    @Test
    void aGroupCannotBeCheckedWhereSomebodyIsExcluded() {
        Client client = files();
        assertThat(client.check("file:plan", "view", "group:staff#member").problem(422))
                .isEqualTo("single_subject_needed");
        assertThat(client.allowed("folder:q1", "view", "group:staff#member")).isTrue();
    }

    @Test
    void expandsAPermissionIntoEverybodyBehindIt() {
        Response expanded = files().send(
                        HttpMethod.POST, "/v1/expand", Map.of("resource", "file:plan", "permission", "view"))
                .expect(200);
        assertThat(expanded.body().at("/tree/kind").asString()).isEqualTo("EXCLUSION");
        assertThat(expanded.body().toString()).contains("\"user:anna\"", "\"user:ben\"", "folder:all#viewer");
    }

    @Test
    void aPermissionCannotBeStored() {
        assertThat(files().write(Map.of("changes", Api.changes("TOUCH", "file:plan#view@user:eve")))
                        .problem(422))
                .isEqualTo("does_not_fit_schema");
    }

    @Test
    void aSchemaCannotTurnAStoredRelationIntoAPermission() {
        Client client = api.tenant();
        client.schema("type user {} type a { relation x: user relation y: user }")
                .expect(200);
        client.touch("a:1#x@user:anna");
        assertThat(client.schema("type user {} type a { permission x = y relation y: user }")
                        .problem(409))
                .isEqualTo("schema_in_use");
    }
}
