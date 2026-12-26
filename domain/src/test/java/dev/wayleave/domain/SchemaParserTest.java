package dev.wayleave.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import dev.wayleave.domain.SchemaException.Problem;
import java.time.Duration;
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
        assertThat(((Schema.Relation) DOCUMENTS.types().get("document").get("viewer")).accepted())
                .extracting(Object::toString)
                .containsExactly("user", "group#member");
        assertThat(SchemaParser.parse(" // nothing").types()).isEmpty();
    }

    @Test
    void namesThePlaceOfASyntaxError() {
        assertThat(problems("type user {\n  relation: user\n}"))
                .containsExactly(new Problem(2, 11, "Expected the name of a relation, found \":\"."));
        assertThat(problems("type user {"))
                .containsExactly(new Problem(
                        1, 12, "Expected \"relation\", \"permission\" or \"}\", found the end of the text."));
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
                        new Problem(4, 12, "There is no type person."),
                        new Problem(4, 12, "The type user has no relation or permission friend."),
                        new Problem(5, 12, "viewer is defined twice."));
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
    void readsPermissions() {
        Schema schema = SchemaParser.parse("""
                type user {}
                type folder { relation viewer: user permission view = viewer }
                type file {
                  relation parent: folder
                  relation owner: user
                  relation banned: user
                  permission view = (owner + parent->view) - banned
                  permission both = owner & (view)
                }""");
        assertThat(schema.types().get("file").values())
                .filteredOn(Schema.Permission.class::isInstance)
                .extracting(member -> ((Schema.Permission) member).expression().toString())
                .containsExactly("(owner + parent->view) - banned", "owner & view");
        assertThat(schema.problemWith(Relationship.parse("file:a#view@user:b")))
                .contains("file#view is computed from (owner + parent->view) - banned and cannot be stored.");
    }

    @Test
    void refusesPermissionsThatAreAmbiguousOrLeadNowhere() {
        assertThat(problems("type a { relation x: a relation y: a permission z = x + y - x }"))
                .containsExactly(
                        new Problem(1, 59, "Put parentheses around one of the parts: + and - are next to each other."));
        assertThat(problems("type a { relation x: a permission z = x->nothing + w + z->x }"))
                .extracting(Problem::message)
                .containsExactly(
                        "The type a has no relation or permission nothing.",
                        "The type a has no relation or permission w.",
                        "z->x: z is not a relation of a.");
        assertThat(problems("type a { relation x: a | a#x permission z = x->x }"))
                .extracting(Problem::message)
                .containsExactly("x->x: x accepts a#x, but an arrow can only follow single objects.");
        assertThat(problems("type a { relation x: a permission z = "
                        + "(".repeat(SchemaParser.MAX_NESTING + 1) + "x" + ")".repeat(SchemaParser.MAX_NESTING + 1)
                        + " }"))
                .hasSize(1);
    }

    @Test
    void refusesAnExclusionThatDependsOnItself() {
        assertThat(problems("type a { relation x: a permission z = x - z }"))
                .containsExactly(new Problem(1, 35, "a#z excludes a#z, which depends on a#z again."));
        // Through another object and another permission.
        assertThat(problems("type a { relation p: a relation x: a permission y = x - w permission w = p->y }"))
                .extracting(Problem::message)
                .containsExactly("a#y excludes a#w, which depends on a#y again.");
        // Depending on itself is fine as long as nothing is excluded on the way.
        SchemaParser.parse("type a { relation p: a relation x: a permission z = x + p->z permission q = x - z }");
    }

    /** Many arrows over a relation with many types: as large as the text allows, and still quick. */
    @Test
    void aLargeSchemaIsValidatedQuickly() {
        StringBuilder text = new StringBuilder("type a { relation r: a");
        for (int i = 0; i < 190; i++) {
            text.append(" | t").append(i);
        }
        for (int i = 0; i < 90; i++) {
            text.append(" permission p%d = m".formatted(i)).append(" - r->m".repeat(60));
        }
        text.append(" relation m: a }");
        for (int i = 0; i < 190; i++) {
            text.append(" type t").append(i).append(" { relation m: a }");
        }
        assertThat(text.length()).isLessThan(SchemaParser.MAX_LENGTH);
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> SchemaParser.parse(text.toString()));
        assertThat(problems("type a { relation x: a permission y = x" + " + x".repeat(SchemaParser.MAX_PARTS) + " }"))
                .extracting(Problem::message)
                .containsExactly("A permission has at most 100 parts.");
        assertThat(problems("type a { relation x: a permission y = x" + " + z->z".repeat(99) + " permission q = x"
                        + " + z->z".repeat(99) + " }"))
                .hasSize(SchemaParser.MAX_PROBLEMS);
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
                .contains("The type document has no relation or permission editor.");
        assertThat(DOCUMENTS.problemWith(Relationship.parse("page:a#viewer@user:b")))
                .contains("The schema has no type page.");
    }

    private static List<Problem> problems(String text) {
        return catchThrowableOfType(SchemaException.class, () -> SchemaParser.parse(text))
                .problems();
    }
}
