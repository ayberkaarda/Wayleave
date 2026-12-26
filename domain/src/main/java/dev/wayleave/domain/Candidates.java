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

    private final Schema schema;
    private final Relationships relationships;
    private final Limits limits;

    private final Set<SubjectSet> seen = new HashSet<>();
    private final NavigableSet<String> found = new TreeSet<>();
    private int depth;

    private Candidates(Schema schema, Relationships relationships, Limits limits) {
        this.schema = schema;
        this.relationships = relationships;
        this.limits = limits;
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
        Deque<SubjectSet> reached = new ArrayDeque<>();
        subject.set().filter(set -> routes.places.contains(Place.of(set))).ifPresent(reached::add);
        // The last level only finds out that nothing follows, so there is one more than relationships in a row.
        int most = limits.depth() + 1;
        nextLevel(most);
        named(routes.relations, List.of(subject)).forEach(one -> reached.add(one.resource()));
        List<SubjectSet> level = spread(reached, routes, wanted);
        while (!level.isEmpty()) {
            nextLevel(most);
            List<Subject> everybody = new ArrayList<>();
            Set<Subject> parents = new LinkedHashSet<>();
            Set<Place> arrows = new HashSet<>();
            for (SubjectSet set : level) {
                everybody.add(new Subject.Everybody(set));
                for (Route route : routes.arrows.getOrDefault(set.relation(), List.of())) {
                    parents.add(new Subject.One(set.object()));
                    arrows.add(new Place(route.permission().type(), route.relation()));
                }
            }
            named(routes.relations, everybody).forEach(one -> reached.add(one.resource()));
            if (!parents.isEmpty()) {
                Map<ObjectRef, List<SubjectSet>> byObject = new HashMap<>();
                level.forEach(set -> byObject.computeIfAbsent(set.object(), one -> new ArrayList<>())
                        .add(set));
                for (Relationship link : named(arrows, parents)) {
                    for (SubjectSet set : byObject.get(link.subject().object())) {
                        for (Route route : routes.arrows.getOrDefault(set.relation(), List.of())) {
                            if (new Place(route.permission().type(), route.relation())
                                    .equals(Place.of(link.resource()))) {
                                reached.add(new SubjectSet(
                                        link.resource().object(),
                                        route.permission().member()));
                            }
                        }
                    }
                }
            }
            level = spread(reached, routes, wanted);
        }
        return found;
    }

    /** Adds the permissions that follow on the same object, and returns the sets that were not seen before. */
    private List<SubjectSet> spread(Deque<SubjectSet> reached, Routes routes, Place wanted) {
        List<SubjectSet> fresh = new ArrayList<>();
        while (!reached.isEmpty()) {
            SubjectSet set = reached.remove();
            if (!see(set)) {
                continue;
            }
            fresh.add(set);
            if (Place.of(set).equals(wanted)) {
                found.add(set.object().id());
            }
            for (String permission : routes.names.getOrDefault(Place.of(set), List.of())) {
                reached.add(new SubjectSet(set.object(), permission));
            }
        }
        return fresh;
    }

    private List<Relationship> named(Collection<Place> relations, Collection<Subject> subjects) {
        if (relations.isEmpty()) {
            return List.of();
        }
        return complete(relationships.of(relations, subjects, limits.sets() + 1));
    }

    /** From the resource to everything in it. */
    private NavigableSet<String> forwards(SubjectSet resource, String type) {
        Deque<SubjectSet> reached = new ArrayDeque<>(List.of(resource));
        while (true) {
            List<SubjectSet> level = new ArrayList<>();
            Map<SubjectSet, Set<String>> arrows = new HashMap<>();
            while (!reached.isEmpty()) {
                SubjectSet set = reached.remove();
                if (!see(set)) {
                    continue;
                }
                switch (schema.member(set)) {
                    case Relation ignored -> level.add(set);
                    case Permission(Expression rule) ->
                        leaves(
                                rule,
                                name -> reached.add(new SubjectSet(set.object(), name.name())),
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
                complete(relationships.singles(level, type, limits.sets() + 1)).forEach(one -> found.add(one.id()));
                complete(relationships.toSets(level, limits.sets() + 1))
                        .forEach(link -> reached.add(link.subject().set().orElseThrow()));
            }
            arrows.forEach((parents, targets) -> complete(relationships.of(parents, limits.sets() + 1))
                    .forEach(link -> targets.forEach(
                            target -> reached.add(new SubjectSet(link.subject().object(), target)))));
            if (found.size() > limits.sets()) {
                throw new LimitExceededException("candidates", limits.sets());
            }
        }
    }

    private boolean see(SubjectSet set) {
        if (!seen.add(set)) {
            return false;
        }
        if (seen.size() > limits.sets()) {
            throw new LimitExceededException("sets", limits.sets());
        }
        return true;
    }

    /** Counts one more relationship in a row. */
    private void nextLevel(int most) {
        if (++depth > most) {
            throw new LimitExceededException("relationships in a row", limits.depth());
        }
    }

    /** One more than allowed was asked for, so a full result shows that something is missing. */
    private <T> List<T> complete(List<T> rows) {
        if (rows.size() > limits.sets()) {
            throw new LimitExceededException("relationships", limits.sets());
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
                                .forEach(one ->
                                        one.member().ifPresent(member -> open.add(new Place(one.type(), member))));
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
