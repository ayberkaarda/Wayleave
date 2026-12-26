package dev.wayleave.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import dev.wayleave.domain.Check.Limits;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class PermissionTest {

    private static final Schema FILES = SchemaParser.parse("""
            type user {}
            type group { relation member: user | group#member }
            type folder {
              relation parent: folder
              relation viewer: user | group#member
              permission view = viewer + parent->view
            }
            type file {
              relation parent: folder
              relation owner: user
              relation reviewer: user
              relation banned: user | group#member
              permission view = (owner + parent->view) - banned
              permission approve = view & reviewer
            }
            """);

    private static final InMemory STATE = InMemory.of(
            "file:plan#parent@folder:q1",
            "folder:q1#parent@folder:all",
            "folder:all#viewer@group:staff#member",
            "group:staff#member@user:anna",
            "group:staff#member@user:ben",
            "file:plan#banned@user:ben",
            "file:plan#reviewer@user:anna",
            "file:plan#owner@user:cem");

    @Test
    void inheritsThroughParentsAndExplainsIt() {
        Explanation why = check("file:plan#view", "user:anna");
        assertThat(why.allowed()).isTrue();
        assertThat(why.rule()).isEqualTo("(owner + parent->view) - banned");
        // The part that grants access and the exclusion that does not apply.
        assertThat(why.because())
                .extracting(Explanation::question)
                .containsExactly("owner + parent->view", "file:plan#banned");
        assertThat(path(why))
                .extracting(Relationship::toString)
                .containsExactly(
                        "file:plan#parent@folder:q1",
                        "folder:q1#parent@folder:all",
                        "folder:all#viewer@group:staff#member",
                        "group:staff#member@user:anna");
    }

    @Test
    void anExclusionWinsAndIsNamedAsTheReason() {
        Explanation why = check("file:plan#view", "user:ben");
        assertThat(why.allowed()).isFalse();
        assertThat(why.because()).singleElement().satisfies(banned -> {
            assertThat(banned.allowed()).isTrue();
            assertThat(banned.path()).containsExactly(Relationship.parse("file:plan#banned@user:ben"));
        });
    }

    @Test
    void anIntersectionNeedsEveryPart() {
        assertThat(check("file:plan#approve", "user:anna").allowed()).isTrue();
        Explanation why = check("file:plan#approve", "user:cem");
        assertThat(why.allowed()).isFalse();
        assertThat(why.because()).extracting(Explanation::question).containsExactly("file:plan#reviewer");
    }

    @Test
    void aDenialNamesEverythingThatDidNotGrantAccess() {
        Explanation why = check("folder:q1#view", "user:eve");
        assertThat(why.because())
                .extracting(Explanation::question)
                .containsExactly("folder:q1#viewer", "folder:q1#parent->view");
    }

    @Test
    void parentsInACircleEndWithoutAccess() {
        InMemory circle = InMemory.of(
                "folder:a#parent@folder:b",
                "folder:b#parent@folder:c",
                "folder:c#parent@folder:a",
                "folder:b#viewer@user:anna");
        for (String folder : List.of("a", "b", "c")) {
            assertThat(check(circle, "folder:" + folder + "#view", "user:anna").allowed())
                    .isTrue();
            assertThat(check(circle, "folder:" + folder + "#view", "user:eve").allowed())
                    .isFalse();
        }
    }

    /** The excluded part is too deep to be answered, so nobody may conclude that the subject is not excluded. */
    @Test
    void anExclusionBeyondTheLimitIsAnError() {
        List<Relationship> all = new ArrayList<>(List.of(
                Relationship.parse("file:a#owner@user:anna"), Relationship.parse("file:a#banned@group:g0#member")));
        for (int i = 0; i < 30; i++) {
            all.add(Relationship.parse("group:g" + i + "#member@group:g" + (i + 1) + "#member"));
        }
        all.add(Relationship.parse("group:g30#member@user:anna"));
        assertThatExceptionOfType(LimitExceededException.class)
                .isThrownBy(() -> check(new InMemory(all), "file:a#view", "user:anna"));
    }

    @Test
    void oneYesIsEnoughEvenIfAnotherPartIsTooDeep() {
        List<Relationship> all = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            all.add(Relationship.parse("group:g" + i + "#member@group:g" + (i + 1) + "#member"));
        }
        all.add(Relationship.parse("folder:a#viewer@group:g0#member"));
        all.add(Relationship.parse("folder:a#parent@folder:b"));
        all.add(Relationship.parse("folder:b#viewer@user:anna"));
        InMemory state = new InMemory(all);
        assertThat(check(state, "folder:a#view", "user:anna").allowed()).isTrue();
        assertThatExceptionOfType(LimitExceededException.class)
                .isThrownBy(() -> check(state, "folder:a#view", "user:eve"));
    }

    /** Each level needs the next one twice, so the full explanation would have 2^40 parts. */
    @Test
    void anExplanationStaysSmall() {
        StringBuilder text = new StringBuilder("type user {} type a { relation x: user permission p0 = x ");
        for (int i = 1; i <= 40; i++) {
            text.append("permission p%d = (p%d + x) & (p%d + x) ".formatted(i, i - 1, i - 1));
        }
        Explanation why = new Check(
                        SchemaParser.parse(text + "}"), InMemory.of("a:1#x@user:anna"), new Limits(25, 10_000))
                .check(new SubjectSet(new ObjectRef("a", "1"), "p40"), Subject.parse("user:anna"));
        assertThat(why.allowed()).isTrue();
        assertThat(why.complete()).isFalse();
    }

    /** The relationships along the first reason of each answer. */
    private static List<Relationship> path(Explanation why) {
        List<Relationship> path = new ArrayList<>(why.path());
        if (!why.because().isEmpty()) {
            path.addAll(path(why.because().getFirst()));
        }
        return path;
    }

    private static Explanation check(String set, String subject) {
        return check(STATE, set, subject);
    }

    private static Explanation check(InMemory state, String set, String subject) {
        return new Check(FILES, state, new Limits(25, 10_000))
                .check(Subject.parse(set).set().orElseThrow(), Subject.parse(subject));
    }
}
