package dev.wayleave;

import static dev.wayleave.Api.changes;
import static org.assertj.core.api.Assertions.assertThat;

import dev.wayleave.Api.Client;
import dev.wayleave.Api.Response;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@IntegrationTest
class RelationshipTest {

    @Autowired
    Api api;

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
        assertThat(anna.body().path("path"))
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

    @Test
    void parallelWritersGetRevisionsWithoutGapsOrDuplicates() throws Exception {
        Client client = api.documents();
        long before = client.touch("document:a#viewer@user:u0");
        List<Callable<Long>> writers = IntStream.rangeClosed(1, 30)
                .<Callable<Long>>mapToObj(i -> () -> client.touch("document:a#viewer@user:u" + i))
                .toList();
        assertThat(Parallel.run(writers))
                .containsExactlyInAnyOrderElementsOf(
                        LongStream.rangeClosed(before + 1, before + 30).boxed().toList());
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
                .extracting(one -> one.asString())
                .containsExactly("document:a#viewer@user:anna");
        Response second = client.get(
                        "/v1/relationships?subjectType=user&subjectId=anna&limit=1&cursor=" + first.text("nextCursor"))
                .expect(200);
        assertThat(second.body().path("items"))
                .extracting(one -> one.asString())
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
        assertThat(api.tenant().check("document:a", "viewer", "user:anna").problem(422))
                .isEqualTo("no_schema");
    }
}
