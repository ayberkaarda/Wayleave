package dev.wayleave.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RelationshipTest {

    @ParameterizedTest
    @ValueSource(strings = {"document:roadmap#viewer@user:anna", "document:a/b.c#viewer@group:design#member"})
    void readsWhatItWrites(String text) {
        assertThat(Relationship.parse(text)).hasToString(text);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "document:a",
                "document:a#viewer",
                "document:a@user:b#viewer",
                "document#viewer@user:b",
                "document:#viewer@user:b",
                "document:a#@user:b",
                "document:a#viewer@user",
                "document:a#viewer@user:b#",
                "document:a#viewer@user:b@user:c",
                "document:a b#viewer@user:b",
                "Document:a#viewer@user:b",
                "document:a#viewer@user:b\n"
            })
    void refusesAnythingElse(String text) {
        assertThatIllegalArgumentException().isThrownBy(() -> Relationship.parse(text));
    }
}
