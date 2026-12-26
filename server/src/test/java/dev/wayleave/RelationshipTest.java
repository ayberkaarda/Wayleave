package dev.wayleave;

import static dev.wayleave.Api.changes;
import static org.assertj.core.api.Assertions.assertThat;

import dev.wayleave.Api.Client;
import dev.wayleave.Api.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
class RelationshipTest {

    @Autowired
    Api api;

    @Autowired
    JdbcClient jdbc;

    @Test
    void checksDirectAndGroupAccessAndShowsThePath() {
        Client client = api.documents();
        long revision = client.touch(
                "document:roadmap#viewer@group:staff#member",
                "group:staff#member@group:design#member",
                "group:design#member@user:anna",
                "document:roadmap#owner@user:ben");

        Response anna = client.check("document:roadmap", "viewer", "user:anna").expect(200);
        assertThat(anna.body().path("allowed").asBoolean()).isTrue();
        assertThat(anna.body().path("revision").asLong()).isEqualTo(revision);
        assertThat(anna.body().at("/explanation/path"))
                .extracting(step -> step.asString())
                .containsExactly(
                        "document:roadmap#viewer@group:staff#member",
                        "group:staff#member@group:design#member",
                        "group:design#member@user:anna");
        assertThat(client.allowed("document:roadmap", "viewer", "group:design#member"))
                .isTrue();
        // An owner is not a viewer: nothing says so.
        assertThat(client.allowed("document:roadmap", "viewer", "user:ben")).isFalse();
        assertThat(client.allowed("document:other", "viewer", "user:anna")).isFalse();
    }

    @Test
    void aDeletedRelationshipGrantsNothingAndCanComeBack() {
        Client client = api.documents();
        long created = client.touch("document:a#viewer@user:anna");
        long deleted = client.delete("document:a#viewer@user:anna");
        assertThat(deleted).isEqualTo(created + 1);
        assertThat(client.allowed("document:a", "viewer", "user:anna")).isFalse();
        client.delete("document:a#viewer@user:anna");
        client.touch("document:a#viewer@user:anna");
        assertThat(client.allowed("document:a", "viewer", "user:anna")).isTrue();
    }

    @Test
    void cyclesEndAndTooDeepIsAnErrorInsteadOfAnAnswer() {
        Client client = api.documents();
        client.touch("group:a#member@group:b#member", "group:b#member@group:a#member");
        assertThat(client.allowed("group:a", "member", "user:anna")).isFalse();

        client.touch(Stream.concat(
                        IntStream.range(1, 26).mapToObj(i -> "group:g" + i + "#member@group:g" + (i + 1) + "#member"),
                        Stream.of("group:g26#member@user:anna"))
                .toArray(String[]::new));
        assertThat(client.allowed("group:g2", "member", "user:anna")).isTrue();
        assertThat(client.check("group:g1", "member", "user:anna").problem(422)).isEqualTo("limit_exceeded");
    }

    @Test
    void aWriteHappensAsAWholeOrNotAtAll() {
        Client client = api.documents();
        long before = client.touch("document:a#viewer@user:anna");

        assertThat(client.write(Map.of(
                                "changes",
                                List.of(
                                        changes("TOUCH", "document:a#viewer@user:ben")
                                                .getFirst(),
                                        changes("CREATE", "document:a#viewer@user:anna")
                                                .getFirst())))
                        .problem(409))
                .isEqualTo("relationship_exists");
        assertThat(client.write(Map.of(
                                "changes",
                                changes("TOUCH", "document:a#viewer@user:ben", "document:a#editor@user:ben")))
                        .problem(422))
                .isEqualTo("does_not_fit_schema");
        assertThat(client.write(Map.of(
                                "preconditions",
                                List.of(Map.of("exists", true, "relationship", "document:a#owner@user:anna")),
                                "changes",
                                changes("TOUCH", "document:a#viewer@user:ben")))
                        .problem(409))
                .isEqualTo("precondition_failed");
        assertThat(client.write(Map.of(
                                "changes",
                                changes("TOUCH", "document:a#viewer@user:ben", "document:a#viewer@user:ben")))
                        .problem(400))
                .isEqualTo("duplicate_change");

        assertThat(client.allowed("document:a", "viewer", "user:ben")).isFalse();
        // Refused writes use up no revision.
        assertThat(client.touch("document:a#viewer@user:eve")).isEqualTo(before + 1);
    }

    @Test
    void preconditionsDecideRacesBetweenWriters() throws Exception {
        Client client = api.documents();
        Callable<Integer> takeOver = () -> client.write(Map.of(
                        "preconditions",
                        List.of(Map.of("exists", false, "relationship", "document:a#owner@user:first")),
                        "changes",
                        changes("CREATE", "document:a#owner@user:first")))
                .status();
        assertThat(Parallel.run(IntStream.range(0, 20).mapToObj(i -> takeOver).toList()))
                .containsOnlyOnce(200)
                .containsOnly(200, 409);
    }

    /** Every write here adds one row, so a state is complete if it has as many rows as its revision promises. */
    @Test
    void aRevisionIsCompleteAsSoonAsItIsVisible() throws Exception {
        Client client = api.documents();
        long before = client.touch("document:a#viewer@user:u0");
        long tenant = jdbc.sql("select max(id) from tenant where revision = :revision")
                .param("revision", before)
                .query(Long.class)
                .single();
        AtomicBoolean writing = new AtomicBoolean(true);
        Callable<Integer> reader = () -> {
            int states = 0;
            while (writing.get()) {
                long revision = revision(tenant);
                assertThat(rows(tenant, revision)).as("state %d", revision).isEqualTo(revision - before + 1);
                states++;
            }
            return states;
        };
        Callable<Integer> writers = () -> {
            try {
                List<Long> revisions = Parallel.run(IntStream.rangeClosed(1, 60)
                        .<Callable<Long>>mapToObj(i -> () -> client.touch("document:a#viewer@user:u" + i))
                        .toList());
                assertThat(revisions)
                        .containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(before + 1, before + 60)
                                .boxed()
                                .toList());
                return revisions.size();
            } finally {
                writing.set(false);
            }
        };
        assertThat(Parallel.run(List.of(writers, reader, reader))).allMatch(count -> count > 0);
    }

    private long revision(long tenant) {
        return jdbc.sql("select revision from tenant where id = :tenant")
                .param("tenant", tenant)
                .query(Long.class)
                .single();
    }

    private long rows(long tenant, long revision) {
        return jdbc.sql("""
                        select count(*) from relationship
                         where tenant_id = :tenant and created_revision <= :revision and deleted_revision > :revision
                        """)
                .param("tenant", tenant)
                .param("revision", revision)
                .query(Long.class)
                .single();
    }

    /**
     * The document refers to one group and Anna is in the other, and both change places in one write. No state ever
     * grants access, but mixing two states would.
     */
    @Test
    void aCheckNeverMixesTwoStates() throws Exception {
        Client client = api.documents();
        String[] one = {"document:a#viewer@group:x#member", "group:y#member@user:anna"};
        String[] other = {"document:a#viewer@group:y#member", "group:x#member@user:anna"};
        client.touch(one);
        AtomicBoolean writing = new AtomicBoolean(true);
        Callable<Integer> writer = () -> {
            try {
                for (int i = 0; i < 60; i++) {
                    List<Map<String, String>> swap = new ArrayList<>(changes("DELETE", i % 2 == 0 ? one : other));
                    swap.addAll(changes("TOUCH", i % 2 == 0 ? other : one));
                    client.write(Map.of("changes", swap)).expect(200);
                }
                return 1;
            } finally {
                writing.set(false);
            }
        };
        Callable<Integer> reader = () -> {
            int checks = 0;
            while (writing.get()) {
                assertThat(client.allowed("document:a", "viewer", "user:anna")).isFalse();
                checks++;
            }
            return checks;
        };
        assertThat(Parallel.run(List.of(writer, reader, reader, reader))).allMatch(count -> count > 0);
    }

    @Test
    void listsWithFiltersPageByPage() {
        Client client = api.documents();
        client.touch(
                "document:a#viewer@user:anna",
                "document:a#viewer@user:ben",
                "document:b#viewer@user:anna",
                "document:b#owner@user:anna");
        client.delete("document:b#owner@user:anna");

        Response first = client.get("/v1/relationships?subjectType=user&subjectId=anna&limit=1")
                .expect(200);
        assertThat(first.body().path("items"))
                .extracting(one -> one.path("relationship").asString())
                .containsExactly("document:a#viewer@user:anna");
        Response second = client.get(
                        "/v1/relationships?subjectType=user&subjectId=anna&limit=1&cursor=" + first.text("nextCursor"))
                .expect(200);
        assertThat(second.body().path("items"))
                .extracting(one -> one.path("relationship").asString())
                .containsExactly("document:b#viewer@user:anna");
        assertThat(second.body().path("nextCursor").isNull()).isTrue();
    }

    @Test
    void saysWhatIsWrongWithARequest() {
        Client client = api.documents();
        assertThat(client.check("document:a", "editor", "user:anna").problem(422))
                .isEqualTo("not_in_schema");
        assertThat(client.check("document:a", "viewer", "person:anna").problem(422))
                .isEqualTo("not_in_schema");
        client.check("document", "viewer", "user:anna").expect(400);
        client.check("document:a", "View er", "user:anna").expect(400);
        client.write(Map.of("changes", List.of())).expect(400);
        client.send(HttpMethod.POST, "/v1/relationships/write", "{\"changes\":[null]}")
                .expect(400);
        client.get("/v1/relationships?cursor=x").expect(400);
        client.send(HttpMethod.POST, "/v1/keys", "{\"name\":\"a\\u0000b\",\"role\":\"READER\"}")
                .expect(400);
        assertThat(client.schema("type user {} // \0").problem(422)).isEqualTo("invalid_schema");
        assertThat(client.schema("x".repeat(2 * 1024 * 1024)).problem(413)).isEqualTo("body_too_large");
        // A typing error in a deletion must not look like success.
        assertThat(client.write(Map.of("changes", changes("DELETE", "document:a#vewer@user:anna")))
                        .problem(422))
                .isEqualTo("does_not_fit_schema");
        assertThat(api.tenant().check("document:a", "viewer", "user:anna").problem(422))
                .isEqualTo("no_schema");
    }
}
