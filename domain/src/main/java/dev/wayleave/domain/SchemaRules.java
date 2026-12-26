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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/** What must be true of a schema as a whole. */
final class SchemaRules {

    /** A member of a type, {@code document#view}. */
    record Place(String type, String member) {
        @Override
        public String toString() {
            return type + "#" + member;
        }
    }

    /** One member needs another to be known. {@code negated} if it asks who is not in it. */
    private record Need(Place on, boolean negated) {}

    private final Map<String, Map<String, Member>> types;
    private final BiConsumer<Place, String> report;
    private final Map<Place, List<Need>> needs = new HashMap<>();

    private SchemaRules(Map<String, Map<String, Member>> types, BiConsumer<Place, String> report) {
        this.types = types;
        this.report = report;
    }

    static void check(Map<String, Map<String, Member>> types, BiConsumer<Place, String> report) {
        new SchemaRules(types, report).check();
    }

    private void check() {
        types.forEach((type, members) -> members.forEach((name, member) -> {
            Place place = new Place(type, name);
            needs.put(place, new ArrayList<>());
            switch (member) {
                case Relation relation -> relation.accepted().forEach(one -> accepted(place, one));
                case Permission permission -> expression(place, permission.expression(), false);
            }
        }));
        // Who is in a set may not depend on who is not in it: that has no answer, or more than one.
        needs.forEach((place, all) -> {
            for (Need need : all) {
                if (need.negated() && reaches(need.on(), place)) {
                    report.accept(
                            place, "%s excludes %s, which depends on %s again.".formatted(place, need.on(), place));
                    return;
                }
            }
        });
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
            needs.get(place).add(new Need(on, negated));
        } else {
            report.accept(place, "The type %s has no relation or permission %s.".formatted(on.type(), on.member()));
        }
    }

    private boolean reaches(Place from, Place to) {
        Set<Place> seen = new HashSet<>(Set.of(from));
        Deque<Place> open = new ArrayDeque<>(seen);
        while (!open.isEmpty()) {
            Place place = open.remove();
            if (place.equals(to)) {
                return true;
            }
            for (Need need : needs.getOrDefault(place, List.of())) {
                if (seen.add(need.on())) {
                    open.add(need.on());
                }
            }
        }
        return false;
    }
}
