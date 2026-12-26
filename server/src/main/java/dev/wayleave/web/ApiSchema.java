package dev.wayleave.web;

import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.JsonSchema;
import io.swagger.v3.oas.models.media.Schema;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.core.ResolvableType;
import org.springframework.stereotype.Component;

/**
 * Makes the OpenAPI document say which fields of a response may be null, so that generated clients have exact types.
 * Every field is always present; the ones marked {@link Nullable} may be null. Requests describe themselves with their
 * validation rules.
 */
@Component
class ApiSchema implements ModelConverter, OpenApiCustomizer {

    private final Map<String, Class<?>> responses = new ConcurrentHashMap<>();

    /** Only remembers which records are used. The schemas are complete when the document is customized. */
    @Override
    public Schema<?> resolve(AnnotatedType type, ModelConverterContext context, Iterator<ModelConverter> chain) {
        remember(ResolvableType.forType(type.getType()));
        return chain.hasNext() ? chain.next().resolve(type, context, chain) : null;
    }

    private void remember(ResolvableType type) {
        Class<?> raw = type.toClass();
        for (ResolvableType argument : type.getGenerics()) {
            remember(argument);
        }
        boolean ours = raw.isRecord() && raw.getName().startsWith("dev.wayleave.");
        // These are bodies that a client sends.
        if (!ours || raw.getSimpleName().matches(".+Request|WriteSchema|CreateKey")) {
            return;
        }
        Class<?> same = responses.put(raw.getSimpleName(), raw);
        if (same != null && !same.equals(raw)) {
            throw new IllegalStateException("The document cannot tell %s from %s".formatted(same, raw));
        }
        if (same == null) {
            for (RecordComponent component : raw.getRecordComponents()) {
                remember(ResolvableType.forType(component.getGenericType()));
            }
        }
    }

    @Override
    public void customise(OpenAPI api) {
        api.getComponents().getSchemas().forEach((name, schema) -> {
            Class<?> raw = responses.get(name);
            if (raw != null) {
                describe(schema, raw);
            }
        });
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void describe(Schema schema, Class<?> raw) {
        Map<String, Schema> properties = schema.getProperties();
        List<String> names = new ArrayList<>();
        for (RecordComponent component : raw.getRecordComponents()) {
            String name = component.getName();
            names.add(name);
            if (component.getAnnotatedType().isAnnotationPresent(Nullable.class)) {
                properties.put(name, nullable(properties.get(name)));
            }
        }
        schema.setRequired(names);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Schema nullable(Schema property) {
        if (property.get$ref() != null) {
            return new JsonSchema().anyOf(List.of(property, new JsonSchema().types(Set.of("null"))));
        }
        Set<String> types = new LinkedHashSet<>(property.getTypes());
        types.add("null");
        property.setTypes(types);
        return property;
    }
}
