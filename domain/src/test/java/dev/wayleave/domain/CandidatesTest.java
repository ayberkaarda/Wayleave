package dev.wayleave.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import dev.wayleave.domain.Check.Limits;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class CandidatesTest {

    private static final Schema GROUPS =
            SchemaParser.parse("type user {} type group { relation member: user | group#member }");
    private static final Place MEMBER = new Place("group", "member");

    /** A list that is cut off would look complete. */
    @Test
    void tooManyIsAnErrorAndNotAShorterList() {
        InMemory wide = new InMemory(IntStream.range(0, 100)
                .mapToObj(i -> Relationship.parse("group:g" + i + "#member@user:anna"))
                .toList());
        Subject anna = Subject.parse("user:anna");
        assertThat(Candidates.resources(GROUPS, wide, new Limits(5, 100), MEMBER, anna))
                .hasSize(100);
        assertThatExceptionOfType(LimitExceededException.class)
                .isThrownBy(() -> Candidates.resources(GROUPS, wide, new Limits(5, 99), MEMBER, anna));

        InMemory full = new InMemory(IntStream.range(0, 100)
                .mapToObj(i -> Relationship.parse("group:g#member@user:u" + i))
                .toList());
        SubjectSet group = new SubjectSet(ObjectRef.parse("group:g"), "member");
        assertThat(Candidates.subjects(GROUPS, full, new Limits(5, 100), group, "user"))
                .hasSize(100);
        assertThatExceptionOfType(LimitExceededException.class)
                .isThrownBy(() -> Candidates.subjects(GROUPS, full, new Limits(5, 99), group, "user"));
    }

    /** Every link leads to 60 permissions, each of them for 60 reasons. */
    @Test
    void theLimitStopsBeforeMemoryDoes() {
        StringBuilder rule = new StringBuilder("r");
        for (int i = 0; i < 60; i++) {
            rule.append(" + up->q").append(i);
        }
        StringBuilder text = new StringBuilder("type user {} type node { relation up: node relation r: user ");
        for (int i = 0; i < 60; i++) {
            text.append("permission q").append(i).append(" = ").append(rule).append(' ');
        }
        Schema schema = SchemaParser.parse(text + "}");
        InMemory state = new InMemory(Stream.concat(
                        Stream.of(Relationship.parse("node:root#r@user:anna")),
                        IntStream.range(0, 10_000).mapToObj(i -> Relationship.parse("node:n" + i + "#up@node:root")))
                .toList());
        assertTimeoutPreemptively(
                Duration.ofSeconds(5),
                () -> assertThatExceptionOfType(LimitExceededException.class)
                        .isThrownBy(() -> Candidates.resources(
                                schema,
                                state,
                                new Limits(25, 10_000),
                                new Place("node", "q0"),
                                Subject.parse("user:anna"))));
    }

    /** Names for the same thing are not more candidates. */
    @Test
    void onlyCandidatesCountTowardsTheirLimit() {
        Schema schema = SchemaParser.parse(
                "type user {} type a { relation owner: user permission edit = owner permission view = edit }");
        InMemory state = new InMemory(IntStream.range(0, 100)
                .mapToObj(i -> Relationship.parse("a:o" + i + "#owner@user:anna"))
                .toList());
        assertThat(Candidates.resources(
                        schema, state, new Limits(5, 100), new Place("a", "view"), Subject.parse("user:anna")))
                .hasSize(100);
    }

    @Test
    void theDepthEndsWhereAlsoACheckEnds() {
        List<Relationship> chain = IntStream.range(0, 6)
                .mapToObj(i -> Relationship.parse(
                        "group:g" + i + "#member@" + (i == 5 ? "user:anna" : "group:g" + (i + 1) + "#member")))
                .toList();
        InMemory state = new InMemory(chain);
        Subject anna = Subject.parse("user:anna");
        SubjectSet first = new SubjectSet(ObjectRef.parse("group:g0"), "member");
        for (int depth : new int[] {5, 6}) {
            Limits limits = new Limits(depth, 1_000);
            Check check = new Check(GROUPS, state, limits);
            if (depth == 6) {
                assertThat(check.check(first, anna).allowed()).isTrue();
                assertThat(Candidates.resources(GROUPS, state, limits, MEMBER, anna))
                        .hasSize(6);
                assertThat(Candidates.subjects(GROUPS, state, limits, first, "user"))
                        .containsExactly("anna");
            } else {
                assertThatExceptionOfType(LimitExceededException.class).isThrownBy(() -> check.check(first, anna));
                assertThatExceptionOfType(LimitExceededException.class)
                        .isThrownBy(() -> Candidates.resources(GROUPS, state, limits, MEMBER, anna));
                assertThatExceptionOfType(LimitExceededException.class)
                        .isThrownBy(() -> Candidates.subjects(GROUPS, state, limits, first, "user"));
            }
        }
    }
}
