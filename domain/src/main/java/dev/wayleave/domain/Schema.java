package dev.wayleave.domain;

import dev.wayleave.domain.SchemaRules.Facts;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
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
    private final Facts facts;

    Schema(Map<String, Map<String, Member>> types, Facts facts) {
        this.facts = facts;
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
        return problemWith(Place.of(set));
    }

    /** Why the schema does not know the relation or permission, or empty if it does. */
    public Optional<String> problemWith(Place place) {
        Map<String, Member> members = types.get(place.type());
        if (members == null) {
            return Optional.of(noType(place.type()));
        }
        return members.containsKey(place.member())
                ? Optional.empty()
                : Optional.of("The type %s has no relation or permission %s.".formatted(place.type(), place.member()));
    }

    /** Why the schema does not know the type, or empty if it does. */
    public Optional<String> problemWithType(String type) {
        return types.containsKey(type) ? Optional.empty() : Optional.of(noType(type));
    }

    /** Why nothing can be known about the subject, or empty if the schema knows it. */
    public Optional<String> problemWith(Subject subject) {
        String type = subject.object().type();
        return subject.set().map(this::problemWith).orElseGet(() -> problemWithType(type));
    }

    /**
     * Why the set cannot be checked for this subject, or empty if it can. A group can be allowed while one of its members
     * is excluded, so a rule with an exclusion says nothing about everybody in a group.
     */
    public Optional<String> cannotAnswer(Place place, Subject subject) {
        return subject.set().isPresent() && facts.excluding().contains(place)
                ? Optional.of("%s excludes somebody, so it can only be checked for a single object and not for %s."
                        .formatted(place, subject))
                : Optional.empty();
    }

    /** Whether everybody who is reached by following relationships has the permission, without any further condition. */
    public boolean isUnconditional(Place place) {
        return !facts.conditional().contains(place);
    }

    /**
     * Everything that a check of this place can read, whatever the relationships are. The rules decide what it means; for
     * reading, it does not matter whether a part grants access or takes it away.
     *
     * @return empty if the rules are too large to find out on each check
     */
    public Optional<List<Step>> steps(Place start) {
        return new Steps().from(start);
    }

    private final class Steps {

        private static final int MOST = 200;
        /** Parts of rules. */
        private static final int MOST_WORK = 2_000;

        private final Set<Step> found = new LinkedHashSet<>();
        private int work;

        Optional<List<Step>> from(Place start) {
            Set<Place> seen = new HashSet<>(Set.of(start));
            Deque<Place> open = new ArrayDeque<>(seen);
            while (!open.isEmpty()) {
                Place place = open.remove();
                Set<Step> here = new LinkedHashSet<>();
                collect(place, new Expression.Name(place.member()), new HashSet<>(), here);
                found.addAll(here);
                if (isTooMuch()) {
                    return Optional.empty();
                }
                for (Step step : here) {
                    Relation relation = (Relation) member(new Place(place.type(), step.relation()));
                    for (Accepted accepted : relation.accepted()) {
                        work++;
                        if (isTooMuch()) {
                            return Optional.empty();
                        }
                        // An arrow asks about the object that is named, a set is followed as it is.
                        step.target()
                                .or(accepted::member)
                                .map(name -> new Place(accepted.type(), name))
                                .filter(seen::add)
                                .ifPresent(open::add);
                    }
                }
            }
            return Optional.of(List.copyOf(found));
        }

        private boolean isTooMuch() {
            return found.size() > MOST || work > MOST_WORK;
        }

        /** What the rule comes down to for the same object, through all permissions that it uses. */
        private void collect(Place from, Expression rule, Set<String> seen, Set<Step> here) {
            work++;
            if (work > MOST_WORK) {
                return;
            }
            switch (rule) {
                case Expression.Name(String name) -> {
                    if (seen.add(name)) {
                        switch (member(new Place(from.type(), name))) {
                            case Relation ignored -> here.add(new Step(from, name, Optional.empty()));
                            case Permission permission -> collect(from, permission.expression(), seen, here);
                        }
                    }
                }
                case Expression.Arrow(String relation, String target) ->
                    here.add(new Step(from, relation, Optional.of(target)));
                case Expression.Union(List<Expression> parts) -> parts.forEach(part -> collect(from, part, seen, here));
                case Expression.Intersection(List<Expression> parts) ->
                    parts.forEach(part -> collect(from, part, seen, here));
                case Expression.Exclusion(Expression base, List<Expression> excluded) -> {
                    collect(from, base, seen, here);
                    excluded.forEach(part -> collect(from, part, seen, here));
                }
            }
        }
    }

    Member member(Place place) {
        return types.get(place.type()).get(place.member());
    }

    private static String noType(String type) {
        return "The schema has no type %s.".formatted(type);
    }
}
