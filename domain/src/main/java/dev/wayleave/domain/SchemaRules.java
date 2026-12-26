package dev.wayleave.domain;

import dev.wayleave.domain.Expression.Arrow;
import dev.wayleave.domain.Expression.Exclusion;
import dev.wayleave.domain.Expression.Intersection;
import dev.wayleave.domain.Expression.Name;
import dev.wayleave.domain.Expression.Union;
import dev.wayleave.domain.Schema.Accepted;
import dev.wayleave.domain.Schema.Member;
import dev.wayleave.domain.Schema.Permission;
import dev.wayleave.domain.Schema.Relation;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/** What must be true of a schema as a whole. */
final class SchemaRules {

    /**
     * What is known about the members of a valid schema.
     *
     * @param excluding members that depend on an exclusion, directly or through others
     * @param conditional members that depend on an exclusion or an intersection
     */
    record Facts(Set<Place> excluding, Set<Place> conditional) {}

    private final Map<String, Map<String, Member>> types;
    private final BiConsumer<Place, String> report;
    /** What each member needs to be known, and whether it asks who is not in it. */
    private final Map<Place, Map<Place, Boolean>> needs = new LinkedHashMap<>();

    private SchemaRules(Map<String, Map<String, Member>> types, BiConsumer<Place, String> report) {
        this.types = types;
        this.report = report;
    }

    /** Reports everything that is wrong. */
    static Facts check(Map<String, Map<String, Member>> types, BiConsumer<Place, String> report) {
        return new SchemaRules(types, report).check();
    }

    private Facts check() {
        types.forEach((type, members) -> members.forEach((name, member) -> {
            Place place = new Place(type, name);
            needs.put(place, new LinkedHashMap<>());
            switch (member) {
                case Relation relation -> relation.accepted().forEach(one -> accepted(place, one));
                case Permission permission -> expression(place, permission.expression(), false);
            }
        }));
        Map<Place, List<Place>> neededBy = new HashMap<>();
        needs.forEach((place, all) -> all.keySet()
                .forEach(on ->
                        neededBy.computeIfAbsent(on, one -> new ArrayList<>()).add(place)));
        // Who is in a set may not depend on who is not in it: that has no answer, or more than one.
        Map<Place, Integer> circles = circles(neededBy);
        Set<Place> excluding = new LinkedHashSet<>();
        needs.forEach((place, all) -> {
            all.forEach((on, negated) -> {
                if (!negated) {
                    return;
                }
                excluding.add(place);
                if (circles.get(on).equals(circles.get(place))) {
                    report.accept(place, "%s excludes %s, which depends on %s again.".formatted(place, on, place));
                }
            });
        });
        Set<Place> conditional = new LinkedHashSet<>(excluding);
        types.forEach((type, members) -> members.forEach((name, member) -> {
            if (member instanceof Permission(Expression rule) && hasIntersection(rule)) {
                conditional.add(new Place(type, name));
            }
        }));
        return new Facts(reachable(excluding, neededBy), reachable(conditional, neededBy));
    }

    private static boolean hasIntersection(Expression rule) {
        return switch (rule) {
            case Name ignored -> false;
            case Arrow ignored -> false;
            case Union(List<Expression> parts) -> parts.stream().anyMatch(SchemaRules::hasIntersection);
            case Intersection ignored -> true;
            case Exclusion(Expression base, List<Expression> excluded) ->
                hasIntersection(base) || excluded.stream().anyMatch(SchemaRules::hasIntersection);
        };
    }

    /** Members that depend on each other get the same number. Takes time in proportion to the needs. */
    private Map<Place, Integer> circles(Map<Place, List<Place>> neededBy) {
        // Kosaraju's algorithm without recursion: a chain of members can be as long as the schema.
        Set<Place> seen = new HashSet<>();
        Deque<Place> finished = new ArrayDeque<>();
        for (Place start : needs.keySet()) {
            if (!seen.add(start)) {
                continue;
            }
            Deque<Map.Entry<Place, Iterator<Place>>> path = new ArrayDeque<>();
            path.push(Map.entry(start, needs.get(start).keySet().iterator()));
            while (!path.isEmpty()) {
                Iterator<Place> rest = path.element().getValue();
                if (!rest.hasNext()) {
                    finished.push(path.pop().getKey());
                    continue;
                }
                Place next = rest.next();
                if (seen.add(next)) {
                    path.push(Map.entry(next, needs.get(next).keySet().iterator()));
                }
            }
        }
        Map<Place, Integer> circles = new HashMap<>();
        int number = 0;
        for (Place start : finished) {
            Deque<Place> open = new ArrayDeque<>(List.of(start));
            while (!open.isEmpty()) {
                Place place = open.remove();
                if (circles.putIfAbsent(place, number) == null) {
                    open.addAll(neededBy.getOrDefault(place, List.of()).stream()
                            .filter(one -> !circles.containsKey(one))
                            .toList());
                }
            }
            number++;
        }
        return circles;
    }

    private static Set<Place> reachable(Set<Place> from, Map<Place, List<Place>> steps) {
        Set<Place> seen = new HashSet<>(from);
        Deque<Place> open = new ArrayDeque<>(from);
        while (!open.isEmpty()) {
            for (Place next : steps.getOrDefault(open.remove(), List.of())) {
                if (seen.add(next)) {
                    open.add(next);
                }
            }
        }
        return seen;
    }

    private void accepted(Place place, Accepted accepted) {
        Map<String, Member> members = types.get(accepted.type());
        if (members == null) {
            report.accept(place, "There is no type %s.".formatted(accepted.type()));
        } else {
            accepted.member().ifPresent(name -> need(place, new Place(accepted.type(), name), false));
        }
    }

    private void expression(Place place, Expression expression, boolean negated) {
        switch (expression) {
            case Name(String name) -> need(place, new Place(place.type(), name), negated);
            case Arrow arrow -> arrow(place, arrow, negated);
            case Union(List<Expression> parts) -> parts.forEach(part -> expression(place, part, negated));
            case Intersection(List<Expression> parts) -> parts.forEach(part -> expression(place, part, negated));
            case Exclusion(Expression base, List<Expression> excluded) -> {
                expression(place, base, negated);
                // Within an exclusion everything counts as negated. Two negations do not make the order less important.
                excluded.forEach(part -> expression(place, part, true));
            }
        }
    }

    private void arrow(Place place, Arrow arrow, boolean negated) {
        Member member = types.get(place.type()).get(arrow.relation());
        if (!(member instanceof Relation(List<Accepted> accepted))) {
            report.accept(place, "%s: %s is not a relation of %s.".formatted(arrow, arrow.relation(), place.type()));
            return;
        }
        for (Accepted one : accepted) {
            if (one.member().isPresent()) {
                report.accept(
                        place,
                        "%s: %s accepts %s, but an arrow can only follow single objects."
                                .formatted(arrow, arrow.relation(), one));
            } else if (types.containsKey(one.type())) {
                need(place, new Place(one.type(), arrow.target()), negated);
            }
        }
    }

    private void need(Place place, Place on, boolean negated) {
        if (types.get(on.type()).containsKey(on.member())) {
            needs.get(place).merge(on, negated, Boolean::logicalOr);
        } else {
            report.accept(place, "The type %s has no relation or permission %s.".formatted(on.type(), on.member()));
        }
    }
}
