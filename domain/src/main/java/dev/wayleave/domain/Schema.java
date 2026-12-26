package dev.wayleave.domain;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The types of objects and their relations. Always valid: {@link SchemaParser} is the only way to get one. */
public final class Schema {

    /** Subjects that a relation accepts: objects of a type, or the sets that a relation of that type makes. */
    public record Accepted(String type, Optional<String> relation) {

        boolean accepts(Subject subject) {
            return type.equals(subject.object().type())
                    && relation.equals(subject.set().map(SubjectSet::relation));
        }

        @Override
        public String toString() {
            return relation.map(name -> type + "#" + name).orElse(type);
        }
    }

    private final Map<String, Map<String, List<Accepted>>> types;

    Schema(Map<String, Map<String, List<Accepted>>> types) {
        this.types = Collections.unmodifiableMap(types);
    }

    /** Types with their relations, in the order of the text. */
    public Map<String, Map<String, List<Accepted>>> types() {
        return types;
    }

    /** Why the relationship does not fit, or empty if it does. */
    public Optional<String> problemWith(Relationship relationship) {
        Optional<String> unknown = problemWith(relationship.resource());
        if (unknown.isPresent()) {
            return unknown;
        }
        SubjectSet resource = relationship.resource();
        List<Accepted> accepted = types.get(resource.object().type()).get(resource.relation());
        return accepted.stream().anyMatch(one -> one.accepts(relationship.subject()))
                ? Optional.empty()
                : Optional.of("%s#%s does not accept %s, only %s."
                        .formatted(
                                resource.object().type(),
                                resource.relation(),
                                relationship.subject(),
                                String.join(
                                        " | ",
                                        accepted.stream()
                                                .map(Accepted::toString)
                                                .toList())));
    }

    /** Why the schema does not know the set, or empty if it does. */
    public Optional<String> problemWith(SubjectSet set) {
        Map<String, List<Accepted>> relations = types.get(set.object().type());
        if (relations == null) {
            return Optional.of(
                    "The schema has no type %s.".formatted(set.object().type()));
        }
        return relations.containsKey(set.relation())
                ? Optional.empty()
                : Optional.of(
                        "The type %s has no relation %s.".formatted(set.object().type(), set.relation()));
    }

    /** Why nothing can be known about the subject, or empty if the schema knows it. */
    public Optional<String> problemWith(Subject subject) {
        return subject.set()
                .map(this::problemWith)
                .orElseGet(() -> types.containsKey(subject.object().type())
                        ? Optional.empty()
                        : Optional.of("The schema has no type %s."
                                .formatted(subject.object().type())));
    }
}
