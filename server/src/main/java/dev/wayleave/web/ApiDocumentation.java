package dev.wayleave.web;

import dev.wayleave.domain.ObjectRef;
import dev.wayleave.domain.Relationship;
import dev.wayleave.domain.Subject;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class ApiDocumentation {

    static {
        text(ObjectRef.class, "document:roadmap");
        text(Subject.class, "user:anna");
        text(Relationship.class, "document:roadmap#viewer@user:anna");
    }

    private static void text(Class<?> type, String example) {
        SpringDocUtils.getConfig().replaceWithSchema(type, new StringSchema().example(example));
    }

    @Bean
    OpenAPI openApi() {
        return new OpenAPI()
                // Relative, so that the document is the same wherever the service runs.
                .servers(List.of(new Server().url("/")))
                .info(new Info()
                        .title("Wayleave API")
                        .version("v1")
                        .description(
                                "Who may do what to which object, and why. Objects, subjects and relationships are text: "
                                        + "document:roadmap, group:staff#member, document:roadmap#viewer@user:anna."))
                .components(new Components()
                        .addSecuritySchemes(
                                "key",
                                new SecurityScheme()
                                        .type(SecurityScheme.Type.HTTP)
                                        .scheme("bearer")))
                .addSecurityItem(new SecurityRequirement().addList("key"));
    }

    /** Every error is a problem document. */
    @Bean
    OpenApiCustomizer responses() {
        return api -> {
            api.getComponents().addSchemas("Problem", problem());
            Content content = new Content()
                    .addMediaType(
                            "application/problem+json",
                            new MediaType().schema(new Schema<>().$ref("#/components/schemas/Problem")));
            for (PathItem path : api.getPaths().values()) {
                for (Operation operation : path.readOperations()) {
                    operation
                            .getResponses()
                            .addApiResponse(
                                    "default",
                                    new ApiResponse()
                                            .description("The request was refused")
                                            .content(content));
                }
            }
        };
    }

    private static Schema<?> problem() {
        Schema<?> violation =
                new ObjectSchema().addProperty("field", new StringSchema()).addProperty("message", new StringSchema());
        violation.setRequired(List.of("field", "message"));
        ArraySchema violations = new ArraySchema();
        violations.setItems(violation);
        violations.setDescription("What is wrong with which field, if the request is invalid");
        Schema<?> mistake = new ObjectSchema()
                .addProperty("line", new IntegerSchema())
                .addProperty("column", new IntegerSchema())
                .addProperty("message", new StringSchema());
        mistake.setRequired(List.of("line", "column", "message"));
        ArraySchema mistakes = new ArraySchema();
        mistakes.setItems(mistake);
        mistakes.setDescription("What is wrong with a schema, if the code is invalid_schema");
        Schema<?> problem = new ObjectSchema()
                .addProperty("status", new IntegerSchema())
                .addProperty("title", new StringSchema())
                .addProperty("detail", new StringSchema().description("For people"))
                .addProperty("code", new StringSchema().description("Stable, for programs"))
                .addProperty("problems", mistakes)
                .addProperty("violations", violations);
        problem.setRequired(List.of("status", "title", "detail", "code"));
        return problem;
    }
}
