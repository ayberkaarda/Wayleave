package dev.wayleave.domain;

import dev.wayleave.domain.Check.Limits;
import dev.wayleave.domain.Expression.Arrow;
import dev.wayleave.domain.Expression.Exclusion;
import dev.wayleave.domain.Expression.Intersection;
import dev.wayleave.domain.Expression.Name;
import dev.wayleave.domain.Expression.Union;
import dev.wayleave.domain.Schema.Permission;
import dev.wayleave.domain.Schema.Relation;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * Finds everything that might be the answer of a list by following relationships. Nothing is missing, but exclusions and
 * intersections are not looked at. Unless {@link Schema#isUnconditional}, each candidate still needs a {@link Check}.
 */
public final class Candidates {

    /** Sets and relationships that may be read for each candidate that may be found. */
    private static final int WORK = 10;

    private final Schema schema;
    private final Relationships relationships;
    private final Limits limits;

    private final Set<SubjectSet> seen = new HashSet<>();
    private final NavigableSet<String> found = new TreeSet<>();
    private final Deque<SubjectSet> reached = new ArrayDeque<>();
    private final int most;
    private int depth;
    private int read;

    private Candidates(Schema schema, Relationships relationships, Limits limits) {
        this.schema = schema;
        this.relationships = relationships;
        this.limits = limits;
        this.most = (int) Math.min((long) WORK * limits.sets(), Integer.MAX_VALUE - 1);
    }

    /**
     * The objects of the type of {@code wanted} that the subject might have it on.
     *
     * @return their IDs
     * @throws LimitExceededException if there are too many to know all of them
     */
    public static NavigableSet<String> resources(
            Schema schema, Relationships relationships, Limits limits, Place wanted, Subject subject) {
        return new Candidates(schema, relationships, limits).backwards(wanted, subject);
    }

    /**
     * The single objects of a type that might have a permission.
     *
     * @return their IDs
     * @throws LimitExceededException if there are too many to know all of them
     */
    public static NavigableSet<String> subjects(
            Schema schema, Relationships relationships, Limits limits, SubjectSet resource, String type) {
        return new Candidates(schema, relationships, limits).forwards(resource, type);
    }

    /** From the sets that name the subject to the sets that contain those, up to the wanted place. */
    private NavigableSet<String> backwards(Place wanted, Subject subject) {
        Routes routes = new Routes(schema, wanted);
        subject.set().filter(set -> routes.places.contains(Place.of(set))).ifPresent(this::reach);
        // The last level only finds out that nothing follows, so there is one more than relationships in a row.
        int levels = limits.depth() + 1;
        nextLevel(levels);
        named(routes.relations, List.of(subject)).forEach(one -> reach(one.resource()));
        List<SubjectSet> level = spread(routes, wanted);
        while (!level.isEmpty()) {
            nextLevel(levels);
            named(
                            routes.relations,
                            level.stream()
                                    .filter(set -> routes.accepted.contains(Place.of(set)))
                                    .<Subject>map(Subject.Everybody::new)
                                    .toList())
                    .forEach(one -> reach(one.resource()));
            followArrows(level, routes);
            level = spread(routes, wanted);
        }
        return found;
    }

    /** What a parent has leads to the permissions of the objects that name it. */
    private void followArrows(List<SubjectSet> level, Routes routes) {
        Map<Subject, Map<Place, Set<String>>> parents = new HashMap<>();
        Set<Place> relations = new HashSet<>();
        for (SubjectSet set : level) {
            for (Route route : routes.arrows.getOrDefault(set.relation(), List.of())) {
                Place relation = new Place(route.permission().type(), route.relation());
                relations.add(relation);
                parents.computeIfAbsent(new Subject.One(set.object()), one -> new HashMap<>())
                        .computeIfAbsent(relation, one -> new HashSet<>())
                        .add(route.permission().member());
            }
        }
        for (Relationship link : named(relations, parents.keySet())) {
            for (String permission : parents.get(link.subject()).getOrDefault(Place.of(link.resource()), Set.of())) {
                reach(new SubjectSet(link.resource().object(), permission));
            }
        }
    }

    /** Adds the permissions that follow on the same object, and returns the sets that were not seen before. */
    private List<SubjectSet> spread(Routes routes, Place wanted) {
        List<SubjectSet> fresh = new ArrayList<>();
        while (!reached.isEmpty()) {
            SubjectSet set = reached.remove();
            fresh.add(set);
            if (Place.of(set).equals(wanted)) {
                find(set.object());
            }
            for (String permission : routes.names.getOrDefault(Place.of(set), List.of())) {
                reach(new SubjectSet(set.object(), permission));
            }
        }
        return fresh;
    }

    private List<Relationship> named(Collection<Place> relations, Collection<Subject> subjects) {
        return relations.isEmpty() || subjects.isEmpty()
                ? List.of()
                : counted(relationships.of(relations, subjects, most - read + 1));
    }

    /** From the resource to everything in it. */
    private NavigableSet<String> forwards(SubjectSet resource, String type) {
        reach(resource);
        while (true) {
            List<SubjectSet> level = new ArrayList<>();
            Map<SubjectSet, Set<String>> arrows = new HashMap<>();
            while (!reached.isEmpty()) {
                SubjectSet set = reached.remove();
                switch (schema.member(set)) {
                    case Relation ignored -> level.add(set);
                    case Permission(Expression rule) ->
                        leaves(
                                rule,
                                name -> reach(new SubjectSet(set.object(), name.name())),
                                arrow -> arrows.computeIfAbsent(
                                                new SubjectSet(set.object(), arrow.relation()), one -> new HashSet<>())
                                        .add(arrow.target()));
                }
            }
            if (level.isEmpty() && arrows.isEmpty()) {
                return found;
            }
            nextLevel(limits.depth());
            if (!level.isEmpty()) {
                counted(relationships.singles(level, type, most - read + 1)).forEach(this::find);
                counted(relationships.toSets(level, most - read + 1))
                        .forEach(link -> reach(link.subject().set().orElseThrow()));
            }
            if (!arrows.isEmpty()) {
                for (Relationship link : counted(relationships.of(arrows.keySet(), most - read + 1))) {
                    for (String target : arrows.get(link.resource())) {
                        reach(new SubjectSet(link.subject().object(), target));
                    }
                }
            }
        }
    }

    private void find(ObjectRef candidate) {
        if (found.add(candidate.id()) && found.size() > limits.sets()) {
            throw new LimitExceededException("candidates", limits.sets());
        }
    }

    /** Remembers a set for the next step, once. Counting happens here, before anything can pile up. */
    private void reach(SubjectSet set) {
        if (seen.add(set)) {
            if (seen.size() > most) {
                throw new LimitExceededException("sets", most);
            }
            reached.add(set);
        }
    }

    /** Counts one more relationship in a row. */
    private void nextLevel(int levels) {
        if (++depth > levels) {
            throw new LimitExceededException("relationships in a row", limits.depth());
        }
    }

    /** One more than allowed was asked for, so a full result shows that something is missing. */
    private <T> List<T> counted(List<T> rows) {
        read += rows.size();
        if (read > most) {
            throw new LimitExceededException("relationships", most);
        }
        return rows;
    }

    /**
     * The parts of a rule that somebody can have the permission through. Who is excluded does not matter here, and who is
     * in all parts of an intersection is also in the first.
     */
    private static void leaves(Expression rule, Consumer<Name> names, Consumer<Arrow> arrows) {
        switch (rule) {
            case Name name -> names.accept(name);
            case Arrow arrow -> arrows.accept(arrow);
            case Union(List<Expression> parts) -> parts.forEach(part -> leaves(part, names, arrows));
            case Intersection(List<Expression> parts) -> leaves(parts.getFirst(), names, arrows);
            case Exclusion(Expression base, List<Expression> ignored) -> leaves(base, names, arrows);
        }
    }

    /** Who has something on an object that {@code relation} names also has {@code permission}. */
    private record Route(String relation, Place permission) {}

    /** The rules that can lead to a place, turned around. */
    private static final class Routes {

        /** Every relation and permission on the way. */
        final Set<Place> places = new LinkedHashSet<>();
        /** Those of them that are stored. */
        final Set<Place> relations = new LinkedHashSet<>();
        /** Those that one of the relations accepts as a subject. */
        final Set<Place> accepted = new HashSet<>();
        /** From a place to the permissions of the same object that follow from it. */
        final Map<Place, List<String>> names = new HashMap<>();
        /** From the target of an arrow to where it leads. */
        final Map<String, List<Route>> arrows = new HashMap<>();

        Routes(Schema schema, Place wanted) {
            Deque<Place> open = new ArrayDeque<>(List.of(wanted));
            while (!open.isEmpty()) {
                Place place = open.remove();
                if (!places.add(place)) {
                    continue;
                }
                switch (schema.member(place)) {
                    case Relation relation -> {
                        relations.add(place);
                        relation.accepted()
                                .forEach(one -> one.member().ifPresent(member -> {
                                    Place inner = new Place(one.type(), member);
                                    accepted.add(inner);
                                    open.add(inner);
                                }));
                    }
                    case Permission(Expression rule) ->
                        leaves(
                                rule,
                                name -> {
                                    Place from = new Place(place.type(), name.name());
                                    names.computeIfAbsent(from, one -> new ArrayList<>())
                                            .add(place.member());
                                    open.add(from);
                                },
                                arrow -> {
                                    arrows.computeIfAbsent(arrow.target(), one -> new ArrayList<>())
                                            .add(new Route(arrow.relation(), place));
                                    Relation parents =
                                            (Relation) schema.member(new Place(place.type(), arrow.relation()));
                                    parents.accepted().forEach(one -> open.add(new Place(one.type(), arrow.target())));
                                });
                }
            }
        }
    }
}
