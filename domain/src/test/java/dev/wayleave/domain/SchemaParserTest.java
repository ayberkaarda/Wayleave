package dev.wayleave.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.wayleave.domain.SchemaException.Problem;
import java.util.List;
import org.junit.jupiter.api.Test;

class SchemaParserTest {

    static final Schema DOCUMENTS = SchemaParser.parse("""
            type user {}
            // Groups can contain groups.
            type group { relation member: user | group#member }
            type document {
              relation owner: user
              relation viewer: user | group#member
            }
            """);

    @Test
    void readsTypesAndRelations() {
        assertThat(DOCUMENTS.types().keySet()).containsExactly("user", "group", "document");
        assertThat(DOCUMENTS.types().get("document").get("viewer"))
                .extracting(Object::toString)
                .containsExactly("user", "group#member");
        assertThat(SchemaParser.parse(" // nothing").types()).isEmpty();
    }

    @Test
    void namesThePlaceOfASyntaxError() {
        assertThat(problems("type user {\n  relation: user\n}"))
                .containsExactly(new Problem(2, 11, "Expected the name of a relation, found \":\"."));
        assertThat(problems("type user {"))
                .containsExactly(new Problem(1, 12, "Expected \"relation\", found the end of the text."));
        assertThat(problems("type User {}"))
                .singleElement()
                .satisfies(
                        problem -> assertThat(problem.message()).startsWith("The name of a type must be lower case"));
        assertThat(problems("type user {} $")).containsExactly(new Problem(1, 14, "Expected \"type\", found \"$\"."));
    }

    @Test
    void reportsEverythingThatDoesNotFitTogether() {
        assertThat(problems("""
                        type user {}
                        type user {}
                        type file {
                          relation viewer: person | user#friend
                          relation viewer: user
                        }"""))
                .containsExactlyInAnyOrder(
                        new Problem(2, 6, "The type user is defined twice."),
                        new Problem(4, 20, "There is no type person."),
                        new Problem(4, 29, "The type user has no relation friend."),
                        new Problem(5, 12, "The relation viewer is defined twice."));
    }

    @Test
    void acceptsEveryKindOfLineEnd() {
        for (String end : List.of("\n", "\r", "\r\n")) {
            assertThat(SchemaParser.parse(String.join(end, "// comment", "type user {}", "type group {}"))
                            .types())
                    .hasSize(2);
            assertThat(problems(String.join(end, "// comment", "type user {}", "$")))
                    .containsExactly(new Problem(3, 1, "Expected \"type\", found \"$\"."));
        }
        assertThat(problems("type user {} // \0")).hasSize(1);
    }

    @Test
    void limitsTheSize() {
        assertThat(problems(" ".repeat(SchemaParser.MAX_LENGTH + 1))).hasSize(1);
        StringBuilder many = new StringBuilder();
        for (int i = 0; i <= SchemaParser.MAX_TYPES; i++) {
            many.append("type t").append(i).append(" {}\n");
        }
        assertThat(problems(many.toString())).hasSize(1);
    }

    @Test
    void saysWhyARelationshipDoesNotFit() {
        assertThat(DOCUMENTS.problemWith(Relationship.parse("document:a#viewer@group:b#member")))
                .isEmpty();
        assertThat(DOCUMENTS.problemWith(Relationship.parse("document:a#owner@group:b#member")))
                .contains("document#owner does not accept group:b#member, only user.");
        // The group itself is not the people in it.
        assertThat(DOCUMENTS.problemWith(Relationship.parse("document:a#viewer@group:b")))
                .isPresent();
        assertThat(DOCUMENTS.problemWith(Relationship.parse("document:a#editor@user:b")))
                .contains("The type document has no relation editor.");
        assertThat(DOCUMENTS.problemWith(Relationship.parse("page:a#viewer@user:b")))
                .contains("The schema has no type page.");
    }

    private static List<Problem> problems(String text) {
        return catchThrowableOfType(SchemaException.class, () -> SchemaParser.parse(text))
                .problems();
    }
}
