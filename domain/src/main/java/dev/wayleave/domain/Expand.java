package dev.wayleave.domain;

import dev.wayleave.domain.Check.Limits;
import dev.wayleave.domain.Expression.Arrow;
import dev.wayleave.domain.Expression.Exclusion;
import dev.wayleave.domain.Expression.Intersection;
import dev.wayleave.domain.Expression.Name;
import dev.wayleave.domain.Expression.Union;
import dev.wayleave.domain.Schema.Permission;
import dev.wayleave.domain.Schema.Relation;
import dev.wayleave.domain.SubjectTree.Kind;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/** Shows everybody behind a set. Each set is shown in full once. */
public final class Expand {

    /** Trees within trees. Writers and readers of JSON do not accept documents that are nested much deeper. */
    static final int MAX_NESTING = 200;

    private final Schema schema;
    private final Relationships relationships;
    private final Limits limits;
    private final Set<SubjectSet> shown = new HashSet<>();
    private int read;
    private int nesting;

    private Expand(Schema schema, Relationships relationships, Limits limits) {
        this.schema = schema;
        this.relationships = relationships;
        this.limits = limits;
    }

    /**
     * Expands a set that the schema knows.
     *
     * @throws LimitExceededException if the tree is larger than the limits. A part of it would look like all of it.
     */
    public static SubjectTree expand(Schema schema, Relationships relationships, Limits limits, SubjectSet set) {
        return new Expand(schema, relationships, limits).set(set, 1);
    }

    private SubjectTree set(SubjectSet set, int depth) {
        if (depth > limits.depth()) {
            throw new LimitExceededException("relationships in a row", limits.depth());
        }
        count(1);
        if (!shown.add(set)) {
            return new SubjectTree(set.toString(), Kind.REPEATED, List.of(), List.of());
        }
        return switch (schema.member(set)) {
            case Permission(Expression rule) -> {
                SubjectTree tree = expression(rule, set.object(), depth);
                yield rule instanceof Name || rule instanceof Arrow
                        ? new SubjectTree(set.toString(), Kind.UNION, List.of(), List.of(tree))
                        : new SubjectTree(set.toString(), tree.kind(), tree.subjects(), tree.parts());
            }
            case Relation ignored -> {
                List<ObjectRef> subjects = new ArrayList<>();
                List<SubjectTree> parts = new ArrayList<>();
                for (Relationship one : read(set)) {
                    one.subject()
                            .set()
                            .ifPresentOrElse(
                                    inner -> parts.add(set(inner, depth + 1)),
                                    () -> subjects.add(one.subject().object()));
                }
                yield new SubjectTree(set.toString(), Kind.UNION, subjects, parts);
            }
        };
    }

    private SubjectTree expression(Expression expression, ObjectRef object, int depth) {
        if (nesting == MAX_NESTING) {
            throw new LimitExceededException("nested rules", MAX_NESTING);
        }
        nesting++;
        try {
            return switch (expression) {
                case Name(String name) -> set(new SubjectSet(object, name), depth);
                case Arrow(String relation, String target) ->
                    new SubjectTree(
                            object + "#" + expression,
                            Kind.UNION,
                            List.of(),
                            read(new SubjectSet(object, relation)).stream()
                                    .map(one -> set(new SubjectSet(one.subject().object(), target), depth + 1))
                                    .toList());
                case Union(List<Expression> parts) -> combined(expression, Kind.UNION, parts, object, depth);
                case Intersection(List<Expression> parts) ->
                    combined(expression, Kind.INTERSECTION, parts, object, depth);
                case Exclusion(Expression base, List<Expression> excluded) ->
                    combined(
                            expression,
                            Kind.EXCLUSION,
                            Stream.concat(Stream.of(base), excluded.stream()).toList(),
                            object,
                            depth);
            };
        } finally {
            nesting--;
        }
    }

    private SubjectTree combined(Expression rule, Kind kind, List<Expression> parts, ObjectRef object, int depth) {
        count(1);
        return new SubjectTree(
                rule.toString(),
                kind,
                List.of(),
                parts.stream().map(part -> expression(part, object, depth)).toList());
    }

    private List<Relationship> read(SubjectSet set) {
        // For the query itself, which may find nothing.
        count(1);
        List<Relationship> found = relationships.of(set, limits.sets() - read + 1);
        count(found.size());
        return found;
    }

    private void count(int more) {
        if (more > limits.sets() - read) {
            throw new LimitExceededException("parts", limits.sets());
        }
        read += more;
    }
}
