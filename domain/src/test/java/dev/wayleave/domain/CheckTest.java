package dev.wayleave.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import dev.wayleave.domain.Check.Limits;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

class CheckTest {

    private static final Limits LIMITS = new Limits(20, 1_000);

    @Test
    void followsGroupsAndExplainsThePath() {
        InMemory state = InMemory.of(
                "document:roadmap#viewer@group:staff#member",
                "group:staff#member@group:design#member",
                "group:design#member@user:anna",
                "group:staff#member@user:ben");

        assertThat(check(state, "document:roadmap#viewer", "user:anna").path())
                .containsExactly(
                        Relationship.parse("document:roadmap#viewer@group:staff#member"),
                        Relationship.parse("group:staff#member@group:design#member"),
                        Relationship.parse("group:design#member@user:anna"));
        assertThat(check(state, "document:roadmap#viewer", "user:eve").allowed())
                .isFalse();
        assertThat(check(state, "document:roadmap#owner", "user:anna").allowed())
                .isFalse();
    }

    @Test
    void takesTheShortestPath() {
        InMemory state = InMemory.of(
                "document:a#viewer@group:b#member", "group:b#member@user:anna", "document:a#viewer@user:anna");
        assertThat(check(state, "document:a#viewer", "user:anna").path())
                .containsExactly(Relationship.parse("document:a#viewer@user:anna"));
    }

    @Test
    void aSetCanBeTheSubject() {
        InMemory state = InMemory.of("document:a#viewer@group:staff#member", "group:staff#member@group:design#member");
        assertThat(check(state, "document:a#viewer", "group:design#member").allowed())
                .isTrue();
        assertThat(check(state, "group:design#member", "group:design#member").allowed())
                .isTrue();
        // The group is not one of its members.
        assertThat(check(state, "document:a#viewer", "group:design").allowed()).isFalse();
    }

    @Test
    void cyclesEndWithoutAccess() {
        InMemory state = InMemory.of(
                "group:a#member@group:b#member", "group:b#member@group:c#member", "group:c#member@group:a#member");
        assertThat(check(state, "group:a#member", "user:anna").allowed()).isFalse();
    }

    @Test
    void depthBeyondTheLimitIsAnErrorAndNeverAnAnswer() {
        // user:anna is behind 20 relationships in the first chain and behind 21 in the second.
        assertThat(check(chain(20), "group:g1#member", "user:anna").path()).hasSize(20);
        assertThatExceptionOfType(LimitExceededException.class)
                .isThrownBy(() -> check(chain(21), "group:g1#member", "user:anna"));
        assertThatExceptionOfType(LimitExceededException.class)
                .isThrownBy(() -> check(chain(21), "group:g1#member", "user:eve"));
    }

    @Test
    void tooManySetsAreAnErrorAndNeverAnAnswer() {
        InMemory state = new InMemory(IntStream.range(0, 1_001)
                .mapToObj(i -> Relationship.parse("document:a#viewer@group:g" + i + "#member"))
                .toList());
        assertThatExceptionOfType(LimitExceededException.class)
                .isThrownBy(() -> check(state, "document:a#viewer", "user:anna"));
    }

    @Test
    void countsSetsAndNotTheWaysToThem() {
        // 101 groups that all refer to the same 100 groups: 10,100 relationships, but only 202 sets.
        List<Relationship> all = new java.util.ArrayList<>();
        for (int outer = 0; outer <= 100; outer++) {
            all.add(Relationship.parse("document:a#viewer@group:o" + outer + "#member"));
            for (int inner = 0; inner < 100; inner++) {
                all.add(Relationship.parse("group:o" + outer + "#member@group:i" + inner + "#member"));
            }
        }
        all.add(Relationship.parse("group:i99#member@user:anna"));
        assertThat(check(new InMemory(all), "document:a#viewer", "user:anna").allowed())
                .isTrue();
    }

    /** Compares with everything that follows from the relationships, computed without any idea of a path. */
    @Property(tries = 2_000)
    void agreesWithTheClosureOfRandomGraphs(@ForAll("graphs") List<Relationship> all) {
        Set<Relationship> closure = closure(all);
        for (String object : List.of("a", "b", "c", "d", "e")) {
            for (String user : List.of("u1", "u2", "u3")) {
                Relationship asked = Relationship.parse("group:" + object + "#member@user:" + user);
                Explanation result = new Check(SchemaParserTest.DOCUMENTS, new InMemory(all), LIMITS)
                        .check(asked.resource(), asked.subject());
                assertThat(result.allowed()).as("%s in %s", asked, all).isEqualTo(closure.contains(asked));
                if (result.allowed()) {
                    assertThat(all).containsAll(result.path());
                    assertThat(result.path().getFirst().resource()).isEqualTo(asked.resource());
                    assertThat(result.path().getLast().subject()).isEqualTo(asked.subject());
                    for (int i = 1; i < result.path().size(); i++) {
                        assertThat(result.path().get(i - 1).subject().set())
                                .contains(result.path().get(i).resource());
                    }
                }
            }
        }
    }

    @Provide
    Arbitrary<List<Relationship>> graphs() {
        Arbitrary<String> groups = Arbitraries.of(
                "group:a#member", "group:b#member", "group:c#member", "group:d#member", "group:e#member");
        Arbitrary<String> subjects = Arbitraries.oneOf(groups, Arbitraries.of("user:u1", "user:u2", "user:u3"));
        return Combinators.combine(groups, subjects)
                .as((group, subject) -> Relationship.parse(group + "@" + subject))
                .list()
                .ofMaxSize(12);
    }

    private static Set<Relationship> closure(List<Relationship> all) {
        Set<Relationship> known = new HashSet<>(all);
        boolean grew = true;
        while (grew) {
            List<Relationship> more = known.stream()
                    .flatMap(outer -> outer.subject().set().stream()
                            .flatMap(set -> known.stream()
                                    .filter(inner -> inner.resource().equals(set))
                                    .map(inner -> new Relationship(outer.resource(), inner.subject()))))
                    .toList();
            grew = known.addAll(more);
        }
        return known;
    }

    private static InMemory chain(int length) {
        return new InMemory(Stream.concat(
                        IntStream.range(1, length)
                                .mapToObj(i -> "group:g" + i + "#member@group:g" + (i + 1) + "#member"),
                        Stream.of("group:g" + length + "#member@user:anna"))
                .map(Relationship::parse)
                .toList());
    }

    private static Explanation check(InMemory state, String resource, String subject) {
        Subject set = Subject.parse(resource);
        return new Check(SchemaParserTest.DOCUMENTS, state, LIMITS)
                .check(set.set().orElseThrow(), Subject.parse(subject));
    }
}
