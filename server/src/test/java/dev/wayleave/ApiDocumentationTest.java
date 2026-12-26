package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.core.util.DefaultIndenter;
import tools.jackson.core.util.DefaultPrettyPrinter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The web console generates its types from this document. */
@IntegrationTest
class ApiDocumentationTest {

    @Autowired
    Api api;

    @Autowired
    JsonMapper json;

    private JsonNode document() {
        return api.tenant().get("/openapi").expect(200).body();
    }

    @Test
    void saysWhatIsTextAndWhatMayBeMissing() {
        JsonNode schemas = document().at("/components/schemas");
        assertThat(schemas.at("/CheckRequest/properties/resource/type").asString())
                .isEqualTo("string");
        assertThat(schemas.at("/CheckRequest/properties/subject/type").asString())
                .isEqualTo("string");
        assertThat(schemas.at("/Explanation/properties/path/items/type").asString())
                .isEqualTo("string");
        assertThat(schemas.at("/Explanation/required").values()).hasSize(6);
        assertThat(schemas.at("/Entry/properties/actorName/type").toString()).contains("null");
        assertThat(schemas.at("/Entry/properties/actor/type").toString()).doesNotContain("null");
        assertThat(document()
                        .at("/paths/~1v1~1check/post/responses/default/content")
                        .toString())
                .contains("application/problem+json", "Problem");
    }

    /** After a change of the API, copy {@code server/build/openapi.json} over the committed file. */
    @Test
    void theCommittedDocumentIsCurrent() throws IOException {
        Path current = Path.of("build/openapi.json");
        String text = json.writerWithDefaultPrettyPrinter()
                .with(new DefaultPrettyPrinter()
                        .withObjectIndenter(new DefaultIndenter("  ", "\n"))
                        .withArrayIndenter(new DefaultIndenter("  ", "\n")))
                .writeValueAsString(document());
        Files.writeString(current, text + "\n");
        assertThat(json.readTree(Files.readString(Path.of("../docs/openapi.json"))))
                .isEqualTo(json.readTree(Files.readString(current)));
    }
}
