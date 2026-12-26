package dev.wayleave.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ExplanationTest {

    /** What limits the memory for answers must grow with everything that a client can make long. */
    @Test
    void theWeightCountsRulesPathsAndParts() {
        Explanation small = Explanation.of("a:1#x", "", true, List.of(), List.of());
        assertThat(small.weight()).isBetween(200, 300);
        assertThat(Explanation.of("a:1#x", "y + ".repeat(3_000), true, List.of(), List.of())
                        .weight())
                .isGreaterThan(2 * 12_000);
        Relationship relationship = Relationship.parse("a:" + "i".repeat(200) + "#x@user:" + "u".repeat(200));
        assertThat(Explanation.of("a:1#x", "", true, List.of(relationship, relationship), List.of())
                        .weight())
                .isGreaterThan(2 * 2 * 400);
        assertThat(Explanation.of("a:1#x", "", true, List.of(), List.of(small, small))
                        .weight())
                .isGreaterThan(3 * 200);
    }
}
