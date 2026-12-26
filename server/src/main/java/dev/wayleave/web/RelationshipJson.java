package dev.wayleave.web;

import dev.wayleave.domain.ObjectRef;
import dev.wayleave.domain.Relationship;
import dev.wayleave.domain.Subject;
import java.util.function.Function;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.ToStringSerializer;

/** Objects, subjects and relationships are written as text, {@code document:roadmap#viewer@user:anna}. */
@Configuration(proxyBeanMethods = false)
class RelationshipJson {

    @Bean
    JsonMapperBuilderCustomizer relationshipsAsText() {
        SimpleModule module = new SimpleModule("relationships");
        add(module, ObjectRef.class, ObjectRef::parse);
        add(module, Subject.class, Subject::parse);
        add(module, Relationship.class, Relationship::parse);
        return builder -> builder.addModule(module);
    }

    private static <T> void add(SimpleModule module, Class<T> type, Function<String, T> parse) {
        module.addSerializer(type, new ToStringSerializer(type));
        module.addDeserializer(type, new FromText<>(type, parse));
    }

    private static final class FromText<T> extends StdDeserializer<T> {

        private final Class<T> type;
        private final Function<String, T> parse;

        FromText(Class<T> type, Function<String, T> parse) {
            super(type);
            this.type = type;
            this.parse = parse;
        }

        @Override
        public T deserialize(JsonParser parser, DeserializationContext context) {
            String text = parser.getValueAsString();
            if (text == null) {
                return type.cast(context.handleUnexpectedToken(type, parser));
            }
            try {
                return parse.apply(text);
            } catch (IllegalArgumentException e) {
                return type.cast(context.handleWeirdStringValue(type, text, "%s", e.getMessage()));
            }
        }
    }
}
