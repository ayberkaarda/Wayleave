package dev.wayleave.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import dev.wayleave.domain.Check.Limits;
import dev.wayleave.domain.SubjectTree.Kind;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ExpandTest {

    private static final Schema SCHEMA = SchemaParser.parse("""
            type user {}
            type group { relation member: user | group#member }
            type folder { relation viewer: user | group#member permission view = viewer }
            type file {
              relation parent: folder
              relation banned: user
              permission view = parent->view - banned
            }
            """);

    @Test
    void showsEverybodyAndHowThePartsCombine() {
        SubjectTree tree = expand(
                InMemory.of(
                        "file:a#parent@folder:b",
                        "folder:b#viewer@group:staff#member",
                        "folder:b#viewer@user:cem",
                        "group:staff#member@user:anna",
                        "file:a#banned@user:eve"),
                "file:a#view");
        assertThat(tree.kind()).isEqualTo(Kind.EXCLUSION);
        assertThat(tree.parts()).extracting(SubjectTree::of).containsExactly("file:a#parent->view", "file:a#banned");
        assertThat(tree.parts().getLast().subjects()).containsExactly(ObjectRef.parse("user:eve"));
        SubjectTree viewer = tree.parts().getFirst().parts().getFirst().parts().getFirst();
        assertThat(viewer.of()).isEqualTo("folder:b#viewer");
        assertThat(viewer.subjects()).containsExactly(ObjectRef.parse("user:cem"));
        assertThat(viewer.parts().getFirst().subjects()).containsExactly(ObjectRef.parse("user:anna"));
    }

    @Test
    void showsASetOnlyOnceSoCyclesEnd() {
        SubjectTree tree =
                expand(InMemory.of("group:a#member@group:b#member", "group:b#member@group:a#member"), "group:a#member");
        assertThat(tree.parts().getFirst().parts())
                .containsExactly(new SubjectTree("group:a#member", Kind.REPEATED, List.of(), List.of()));
    }

    @Test
    void aTreeThatIsTooLargeIsAnErrorAndNotCutOff() {
        InMemory state = new InMemory(IntStream.range(0, 100)
                .mapToObj(i -> Relationship.parse("group:a#member@user:u" + i))
                .toList());
        assertThat(expand(state, "group:a#member", 102).subjects()).hasSize(100);
        assertThatExceptionOfType(LimitExceededException.class).isThrownBy(() -> expand(state, "group:a#member", 101));
    }

    /** Each folder names the same relation again and again, which reads nothing but makes the tree larger. */
    @Test
    void repeatedPartsCountToo() {
        Schema schema = SchemaParser.parse(
                "type user {} type a { relation x: user permission y = x" + " + x".repeat(99) + " }");
        assertThatExceptionOfType(LimitExceededException.class)
                .isThrownBy(() -> Expand.expand(
                        schema,
                        new InMemory(List.of()),
                        new Limits(25, 50),
                        new SubjectSet(ObjectRef.parse("a:1"), "y")));
    }

    private static SubjectTree expand(InMemory state, String set) {
        return expand(state, set, 1_000);
    }

    private static SubjectTree expand(InMemory state, String set, int most) {
        return Expand.expand(
                SCHEMA, state, new Limits(25, most), Subject.parse(set).set().orElseThrow());
    }
}
