package dev.wayleave.domain;

import dev.wayleave.domain.SchemaRules.Place;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The types of objects with their relations and permissions. Always valid: {@link SchemaParser} is the only way to get
 * one.
 */
public final class Schema {

    /** What a type defines: something that is stored, or something that follows from it. */
    public sealed interface Member {}

    /** Stored in relationships with one of the accepted subjects. */
    public record Relation(List<Accepted> accepted) implements Member {}

    /** Computed. No relationship can grant it directly. */
    public record Permission(Expression expression) implements Member {}

    /** Subjects that a relation accepts: objects of a type, or the sets that a member of that type makes. */
    public record Accepted(String type, Optional<String> member) {

        boolean accepts(Subject subject) {
            return type.equals(subject.object().type())
                    && member.equals(subject.set().map(SubjectSet::relation));
        }

        @Override
        public String toString() {
            return member.map(name -> type + "#" + name).orElse(type);
        }
    }

    private final Map<String, Map<String, Member>> types;
    /** Members that depend on an exclusion. */
    private final Set<Place> excluding;

    Schema(Map<String, Map<String, Member>> types, Set<Place> excluding) {
        this.excluding = Set.copyOf(excluding);
        this.types = Collections.unmodifiableMap(types);
    }

    /** Types with their members, in the order of the text. */
    public Map<String, Map<String, Member>> types() {
        return types;
    }

    /** The member that a set is about. The set must be known. */
    Member member(SubjectSet set) {
        return types.get(set.object().type()).get(set.relation());
    }

    /** Why the relationship does not fit, or empty if it does. */
    public Optional<String> problemWith(Relationship relationship) {
        SubjectSet resource = relationship.resource();
        Optional<String> unknown = problemWith(resource);
        if (unknown.isPresent()) {
            return unknown;
        }
        String asked = resource.object().type() + "#" + resource.relation();
        return switch (member(resource)) {
            case Permission permission ->
                Optional.of("%s is computed from %s and cannot be stored.".formatted(asked, permission.expression()));
            case Relation relation ->
                relation.accepted().stream().anyMatch(one -> one.accepts(relationship.subject()))
                        ? Optional.empty()
                        : Optional.of("%s does not accept %s, only %s."
                                .formatted(
                                        asked,
                                        relationship.subject(),
                                        String.join(
                                                " | ",
                                                relation.accepted().stream()
                                                        .map(Accepted::toString)
                                                        .toList())));
        };
    }

    /** Why the schema does not know the set, or empty if it does. */
    public Optional<String> problemWith(SubjectSet set) {
        Map<String, Member> members = types.get(set.object().type());
        if (members == null) {
            return Optional.of(noType(set.object().type()));
        }
        return members.containsKey(set.relation())
                ? Optional.empty()
                : Optional.of("The type %s has no relation or permission %s."
                        .formatted(set.object().type(), set.relation()));
    }

    /** Why nothing can be known about the subject, or empty if the schema knows it. */
    public Optional<String> problemWith(Subject subject) {
        String type = subject.object().type();
        return subject.set()
                .map(this::problemWith)
                .orElseGet(() -> types.containsKey(type) ? Optional.empty() : Optional.of(noType(type)));
    }

    /**
     * Why the set cannot be checked for this subject, or empty if it can. A group can be allowed while one of its members
     * is excluded, so a rule with an exclusion says nothing about everybody in a group.
     */
    public Optional<String> cannotAnswer(SubjectSet set, Subject subject) {
        Place place = new Place(set.object().type(), set.relation());
        return subject.set().isPresent() && excluding.contains(place)
                ? Optional.of("%s excludes somebody, so it can only be checked for a single object and not for %s."
                        .formatted(place, subject))
                : Optional.empty();
    }

    private static String noType(String type) {
        return "The schema has no type %s.".formatted(type);
    }
}
