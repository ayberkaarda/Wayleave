package dev.wayleave.domain;

import dev.wayleave.domain.Expression.Arrow;
import dev.wayleave.domain.Expression.Exclusion;
import dev.wayleave.domain.Expression.Intersection;
import dev.wayleave.domain.Expression.Name;
import dev.wayleave.domain.Expression.Union;
import dev.wayleave.domain.Schema.Permission;
import dev.wayleave.domain.Schema.Relation;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Computes the members of every set by adding what follows until nothing changes. Slow and simple on purpose, and
 * without anything that {@link Check} does: no walk, no assumptions, no memory of partial answers.
 *
 * <p>Sets are computed in layers, so that everything that is excluded is finished before anybody asks for it.
 */
final class ReferenceEvaluator {

    private final Schema schema;
    private final List<Relationship> all;
    private final Set<ObjectRef> objects;
    private final Map<SubjectSet, Set<ObjectRef>> members = new HashMap<>();

    ReferenceEvaluator(Schema schema, List<Relationship> all, Set<ObjectRef> objects) {
        this.schema = schema;
        this.all = all;
        this.objects = objects;
        Map<String, Integer> layers = layers();
        int last = layers.values().stream().mapToInt(layer -> layer).max().orElse(0);
        for (int layer = 0; layer <= last; layer++) {
            boolean grew = true;
            while (grew) {
                grew = false;
                for (ObjectRef object : objects) {
                    for (String name : schema.types().get(object.type()).keySet()) {
                        if (layers.get(object.type() + "#" + name) == layer) {
                            SubjectSet set = new SubjectSet(object, name);
                            grew |= members.computeIfAbsent(set, one -> new HashSet<>())
                                    .addAll(compute(set));
                        }
                    }
                }
            }
        }
    }

    boolean contains(SubjectSet set, ObjectRef subject) {
        return members.get(set).contains(subject);
    }

    private Set<ObjectRef> compute(SubjectSet set) {
        return switch (schema.member(set)) {
            case Permission(Expression expression) -> compute(expression, set.object());
            case Relation ignored -> {
                Set<ObjectRef> found = new HashSet<>();
                for (Relationship one : all) {
                    if (one.resource().equals(set)) {
                        found.addAll(one.subject()
                                .set()
                                .map(this::now)
                                .orElse(Set.of(one.subject().object())));
                    }
                }
                yield found;
            }
        };
    }

    private Set<ObjectRef> compute(Expression expression, ObjectRef object) {
        return switch (expression) {
            case Name(String name) -> new HashSet<>(now(new SubjectSet(object, name)));
            case Arrow(String relation, String target) -> {
                Set<ObjectRef> found = new HashSet<>();
                for (Relationship one : all) {
                    if (one.resource().equals(new SubjectSet(object, relation))) {
                        found.addAll(now(new SubjectSet(one.subject().object(), target)));
                    }
                }
                yield found;
            }
            case Union(List<Expression> parts) -> {
                Set<ObjectRef> found = new HashSet<>();
                parts.forEach(part -> found.addAll(compute(part, object)));
                yield found;
            }
            case Intersection(List<Expression> parts) -> {
                Set<ObjectRef> found = new HashSet<>(objects);
                parts.forEach(part -> found.retainAll(compute(part, object)));
                yield found;
            }
            case Exclusion(Expression base, List<Expression> excluded) -> {
                Set<ObjectRef> found = compute(base, object);
                excluded.forEach(part -> found.removeAll(compute(part, object)));
                yield found;
            }
        };
    }

    private Set<ObjectRef> now(SubjectSet set) {
        return members.getOrDefault(set, Set.of());
    }

    /** A set is in the layer of what it needs or above, and strictly above of what it excludes. */
    private Map<String, Integer> layers() {
        Map<String, Integer> layers = new HashMap<>();
        schema.types().forEach((type, names) -> names.keySet().forEach(name -> layers.put(type + "#" + name, 0)));
        boolean moved = true;
        while (moved) {
            moved = false;
            for (var type : schema.types().entrySet()) {
                for (var member : type.getValue().entrySet()) {
                    int needed = switch (member.getValue()) {
                        case Relation(var accepted) ->
                            accepted.stream()
                                    .filter(one -> one.member().isPresent())
                                    .mapToInt(one -> layers.get(one.toString()))
                                    .max()
                                    .orElse(0);
                        case Permission(Expression expression) -> layer(expression, type.getKey(), layers);
                    };
                    if (needed > layers.size()) {
                        throw new IllegalArgumentException("An exclusion depends on itself");
                    }
                    moved |= layers.put(type.getKey() + "#" + member.getKey(), needed) != needed;
                }
            }
        }
        return layers;
    }

    private int layer(Expression expression, String type, Map<String, Integer> layers) {
        return switch (expression) {
            case Name(String name) -> layers.get(type + "#" + name);
            case Arrow(String relation, String target) ->
                ((Relation) schema.types().get(type).get(relation))
                        .accepted().stream()
                                .mapToInt(one -> layers.get(one.type() + "#" + target))
                                .max()
                                .orElse(0);
            case Union(List<Expression> parts) -> highest(parts, type, layers);
            case Intersection(List<Expression> parts) -> highest(parts, type, layers);
            case Exclusion(Expression base, List<Expression> excluded) ->
                Math.max(layer(base, type, layers), highest(excluded, type, layers) + 1);
        };
    }

    private int highest(List<Expression> parts, String type, Map<String, Integer> layers) {
        return parts.stream().mapToInt(part -> layer(part, type, layers)).max().orElse(0);
    }
}
