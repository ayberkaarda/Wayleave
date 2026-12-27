package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.wayleave.Api.Client;
import dev.wayleave.Api.Response;
import dev.wayleave.relationships.HistoryCleanUp;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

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

    /** Anna is banned everywhere. The page is empty, but it is not the end. */
    @Test
    void aPageEndsAfterManyChecksAndSaysThatThereIsMore() {
        Client client = files();
        for (String relation : List.of("parent@folder:sub", "banned@user:anna")) {
            for (int part = 0; part < 2; part++) {
                int first = part * 600;
                client.touch(IntStream.range(first, first + 600)
                        .mapToObj(i -> "file:%04d#%s".formatted(i, relation))
                        .toArray(String[]::new));
            }
        }
        Map<String, Object> more = new HashMap<>();
        List<String> all = new ArrayList<>();
        int pages = 0;
        do {
            Response response = resources(client, "view", "user:anna", more);
            all.addAll(items(response));
            pages++;
            more.put("cursor", response.text("nextCursor"));
        } while (!more.get("cursor").equals(""));
        assertThat(pages).isGreaterThan(1);
        assertThat(all).hasSize(8);
    }

    /** What ends between two pages is still in the list, because all pages show one state. */
    @Test
    void anEndBetweenTwoPagesDoesNotMixStates() {
        Client client = files();
        Instant end = Instant.now().plusMillis(1_500);
        client.write(Map.of(
                        "changes",
                        List.of(Map.of(
                                "operation", "TOUCH",
                                "relationship", "folder:sub#viewer@user:guest",
                                "expiresAt", end.toString()))))
                .expect(200);
        Response first = resources(client, "view", "user:guest", Map.of("limit", 5));
        assertThat(items(first)).hasSize(5);
        await().until(() -> Instant.now().isAfter(end.plusMillis(50)));
        assertThat(items(resources(client, "view", "user:guest", Map.of()))).isEmpty();
        assertThat(items(resources(client, "view", "user:guest", Map.of("cursor", first.text("nextCursor")))))
                .hasSize(4);
    }

    @Test
    void aCursorIsOnlyGoodForItsTenantAndNotForever() {
        Client client = files();
        String cursor =
                resources(client, "view", "user:anna", Map.of("limit", 1)).text("nextCursor");
        assertThat(resources(api.tenantWith(FILES), "view", "user:anna", Map.of("cursor", cursor))
                        .problem(400))
                .isEqualTo("invalid_cursor");
        int middle = cursor.length() / 2;
        String changed =
                cursor.substring(0, middle) + (cursor.charAt(middle) == 'A' ? 'B' : 'A') + cursor.substring(middle + 1);
        for (String wrong : List.of("", "x", "wc_", "wc_AAAA", cursor + "!", cursor + "AAAA", changed)) {
            assertThat(resources(client, "view", "user:anna", Map.of("cursor", wrong))
                            .problem(400))
                    .as(wrong)
                    .isEqualTo("invalid_cursor");
        }
        // For another question it would leave out the beginning.
        assertThat(resources(client, "view", "user:ben", Map.of("cursor", cursor))
                        .problem(400))
                .isEqualTo("invalid_cursor");
        assertThat(resources(client, "read", "user:anna", Map.of("cursor", cursor))
                        .problem(400))
                .isEqualTo("invalid_cursor");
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

    /** After a restore the same revision will get another content, so nothing may be answered or kept about it. */
    @Test
    void aCursorOfALostStateIsRefused() {
        Client client = files();
        client.touch("file:late#parent@folder:sub");
        String cursor =
                resources(client, "view", "user:anna", Map.of("limit", 1)).text("nextCursor");
        JdbcClient.create(new DriverManagerDataSource(Infrastructure.database().getJdbcUrl(), "postgres", "superuser"))
                .sql("""
                        set session_replication_role = replica;
                        delete from relationship where (tenant_id, created_revision) in (
                               select id, revision from tenant order by id desc limit 1);
                        delete from revision where (tenant_id, revision) in (
                               select id, revision from tenant order by id desc limit 1);
                        update tenant set revision = revision - 1 where id = (select max(id) from tenant)
                        """)
                .update();
        assertThat(resources(client, "view", "user:anna", Map.of("cursor", cursor))
                        .problem(410))
                .isEqualTo("cursor_expired");
    }

    @Test
    void aCursorWithAnImpossibleMomentIsRefused() {
        Client client = files();
        for (long moment : new long[] {Long.MIN_VALUE, -1, Long.MAX_VALUE}) {
            String cursor = "wc_"
                    + Base64.getUrlEncoder()
                            .withoutPadding()
                            .encodeToString(ByteBuffer.allocate(48)
                                    .putLong(32, 1)
                                    .putLong(40, moment)
                                    .array());
            assertThat(resources(client, "view", "user:anna", Map.of("cursor", cursor))
                            .problem(400))
                    .isEqualTo("invalid_cursor");
        }
    }
}
