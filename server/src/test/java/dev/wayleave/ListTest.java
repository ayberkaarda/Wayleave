package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;

import dev.wayleave.Api.Client;
import dev.wayleave.Api.Response;
import dev.wayleave.relationships.HistoryCleanUp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

@IntegrationTest
class ListTest {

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
              permission read = parent->view
              permission view = parent->view - banned
            }
            """;

    @Autowired
    Api api;

    @Autowired
    HistoryCleanUp cleanUp;

    private Client files() {
        Client client = api.tenant();
        client.schema(FILES).expect(200);
        client.touch(
                "folder:sub#parent@folder:all",
                "folder:all#viewer@group:staff#member",
                "group:staff#member@user:anna",
                "group:staff#member@user:ben",
                "folder:other#viewer@user:cem");
        client.touch(IntStream.range(0, 9)
                .mapToObj(i -> "file:f" + i + "#parent@folder:sub")
                .toArray(String[]::new));
        client.touch("file:f3#banned@user:anna", "file:other#parent@folder:other");
        return client;
    }

    private static Response resources(Client client, String permission, String subject, Map<String, ?> more) {
        Map<String, Object> body = new HashMap<>(Map.of("type", "file", "permission", permission, "subject", subject));
        body.putAll(more);
        return client.send(HttpMethod.POST, "/v1/list-resources", body);
    }

    private static Response subjects(Client client, String resource, String permission) {
        return client.send(
                HttpMethod.POST,
                "/v1/list-subjects",
                Map.of("resource", resource, "permission", permission, "type", "user"));
    }

    private static List<String> items(Response response) {
        List<String> items = new ArrayList<>();
        response.expect(200).body().required("items").forEach(one -> items.add(one.asString()));
        return items;
    }

    @Test
    void listsBothWays() {
        Client client = files();
        assertThat(items(resources(client, "read", "user:anna", Map.of()))).hasSize(9);
        assertThat(items(resources(client, "view", "user:anna", Map.of())))
                .hasSize(8)
                .doesNotContain("file:f3");
        assertThat(items(resources(client, "view", "user:eve", Map.of()))).isEmpty();
        assertThat(items(resources(client, "read", "group:staff#member", Map.of())))
                .hasSize(9);
        assertThat(resources(client, "view", "group:staff#member", Map.of()).problem(422))
                .isEqualTo("single_subject_needed");
        assertThat(items(subjects(client, "file:f3", "read"))).containsExactly("user:anna", "user:ben");
        assertThat(items(subjects(client, "file:f3", "view"))).containsExactly("user:ben");
        assertThat(items(subjects(client, "file:none", "view"))).isEmpty();
        assertThat(resources(client, "edit", "user:anna", Map.of()).problem(422))
                .isEqualTo("not_in_schema");
        assertThat(items(resources(api.tenantWith(FILES), "read", "user:anna", Map.of())))
                .isEmpty();
    }

    /** All pages show the state of the first one, whatever is written in between. */
    @Test
    void pagesBelongTogether() {
        Client client = files();
        List<String> all = new ArrayList<>();
        Map<String, Object> more = new HashMap<>(Map.of("limit", 3));
        for (int page = 0; ; page++) {
            Response response = resources(client, "view", "user:anna", more);
            all.addAll(items(response));
            if (response.body().path("nextCursor").isNull()) {
                break;
            }
            assertThat(page).isLessThan(5);
            client.delete("file:f" + (8 - page) + "#parent@folder:sub");
            more.put("cursor", response.text("nextCursor"));
        }
        assertThat(all)
                .containsExactly(
                        "file:f0", "file:f1", "file:f2", "file:f4", "file:f5", "file:f6", "file:f7", "file:f8");
        assertThat(items(resources(client, "view", "user:anna", Map.of()))).hasSizeLessThan(8);
    }

    @Test
    void aCursorIsOnlyGoodForItsTenantAndNotForever() {
        Client client = files();
        String cursor =
                resources(client, "view", "user:anna", Map.of("limit", 1)).text("nextCursor");
        assertThat(resources(api.tenantWith(FILES), "view", "user:anna", Map.of("cursor", cursor))
                        .problem(400))
                .isIn("invalid_token", "invalid_cursor");
        for (String wrong :
                List.of("", "x", "wt_a.0.", cursor + "!", cursor.replaceFirst("\\..*", ".99999999999999999.!"))) {
            resources(client, "view", "user:anna", Map.of("cursor", wrong)).expect(400);
        }
        resources(client, "view", "user:anna", Map.of("cursor", cursor, "consistency", Map.of("mode", "FULL")))
                .expect(400);
        resources(client, "view", "user:anna", Map.of("limit", 201)).expect(400);
        client.touch("folder:other#viewer@user:eve");
        resources(client, "view", "user:anna", Map.of("cursor", cursor)).expect(200);
        cleanUp.run(Duration.ZERO);
        assertThat(resources(client, "view", "user:anna", Map.of("cursor", cursor))
                        .problem(410))
                .isEqualTo("cursor_expired");
    }
}
