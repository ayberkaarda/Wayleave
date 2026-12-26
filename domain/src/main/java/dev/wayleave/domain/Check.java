package dev.wayleave.domain;

import dev.wayleave.domain.Expression.Arrow;
import dev.wayleave.domain.Expression.Exclusion;
import dev.wayleave.domain.Expression.Intersection;
import dev.wayleave.domain.Expression.Name;
import dev.wayleave.domain.Expression.Union;
import dev.wayleave.domain.Schema.Permission;
import dev.wayleave.domain.Schema.Relation;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Finds out whether a subject is in a set: directly, through other sets, or by the rule of a permission. */
public final class Check {

    /**
     * How far one check may go.
     *
     * @param depth relationships on the longest path
     * @param sets sets that are looked at in total
     */
    public record Limits(int depth, int sets) {
        public Limits {
            if (depth < 1 || sets < 1) {
                throw new IllegalArgumentException("Limits must be positive");
            }
        }
    }

    private final Schema schema;
    private final Relationships relationships;
    private final Limits limits;

    public Check(Schema schema, Relationships relationships, Limits limits) {
        this.schema = schema;
        this.relationships = relationships;
        this.limits = limits;
    }

    /**
     * Answers the question and says why. The schema must know the set and the subject.
     *
     * @throws LimitExceededException if the answer is not known within the limits
     */
    public Explanation check(SubjectSet resource, Subject subject) {
        return new Walk(subject).set(resource, 1).why();
    }

    /**
     * An answer that may rest on an assumption.
     *
     * @param assumes the lowest place in {@link Walk#open} of a permission that was assumed to be denied because its own
     *     answer was still being worked out, or {@link #NOTHING}
     */
    private record Answer(Explanation why, int assumes) {

        static final int NOTHING = Integer.MAX_VALUE;

        boolean allowed() {
            return why.allowed();
        }
    }

    /**
     * One check for one subject.
     *
     * <p>Permissions can depend on themselves through relationships. A permission that is met again while its answer is
     * being worked out counts as denied there: if there is a reason to grant it, there is also one without the detour. A
     * "no" that rests on such an assumption is only valid in this place and is not remembered. A "yes" always is. The
     * schema makes sure that an exclusion never asks about something that is still open, so what is excluded is always
     * known for certain.
     */
    private final class Walk {

        private final Subject subject;
        private final Map<SubjectSet, Explanation> known = new HashMap<>();
        private final Map<SubjectSet, Integer> open = new HashMap<>();
        private int looked;

        Walk(Subject subject) {
            this.subject = subject;
        }

        private Answer set(SubjectSet set, int depth) {
            if (isSubject(set)) {
                return new Answer(plain(set, true, List.of(), List.of()), Answer.NOTHING);
            }
            Explanation before = known.get(set);
            if (before != null) {
                return new Answer(before, Answer.NOTHING);
            }
            Integer place = open.get(set);
            if (place != null) {
                return new Answer(plain(set, false, List.of(), List.of()), place);
            }
            Answer answer = switch (schema.member(set)) {
                case Relation ignored -> relations(set.toString(), List.of(set), depth);
                case Permission permission -> permission(set, permission.expression(), depth);
            };
            if (answer.assumes() == Answer.NOTHING) {
                known.put(set, answer.why());
            }
            return answer;
        }

        private Answer permission(SubjectSet set, Expression rule, int depth) {
            look(1);
            int place = open.size();
            open.put(set, place);
            Answer answer;
            try {
                answer = expression(rule, set.object(), depth);
            } finally {
                open.remove(set);
            }
            Explanation why = answer.why();
            // A rule of one part has nothing to say that the part does not say itself.
            Explanation explained = rule instanceof Name || rule instanceof Arrow
                    ? Explanation.of(set.toString(), rule.toString(), why.allowed(), List.of(), List.of(why))
                    : why.answering(set.toString(), rule.toString(), List.of());
            return new Answer(
                    explained,
                    // What only assumed that this set is denied is certain now: it is.
                    why.allowed() || answer.assumes() >= place ? Answer.NOTHING : answer.assumes());
        }

        private Answer expression(Expression expression, ObjectRef object, int depth) {
            return switch (expression) {
                case Name(String name) -> set(new SubjectSet(object, name), depth);
                case Arrow arrow -> arrow(arrow, object, depth);
                case Union(List<Expression> parts) -> union(expression, parts, object, depth);
                case Intersection(List<Expression> parts) -> intersection(expression, parts, object, depth);
                case Exclusion exclusion -> exclusion(exclusion, object, depth);
            };
        }

        /** One yes is enough, even if another part cannot be answered within the limits. */
        private Answer union(Expression rule, List<Expression> parts, ObjectRef object, int depth) {
            List<Answer> denied = new ArrayList<>();
            LimitExceededException unknown = null;
            for (Expression part : parts) {
                try {
                    Answer answer = expression(part, object, depth);
                    if (answer.allowed()) {
                        return combined(rule, true, List.of(answer));
                    }
                    denied.add(answer);
                } catch (LimitExceededException e) {
                    unknown = e;
                }
            }
            if (unknown != null) {
                throw unknown;
            }
            return combined(rule, false, denied);
        }

        private Answer intersection(Expression rule, List<Expression> parts, ObjectRef object, int depth) {
            List<Answer> allowed = new ArrayList<>();
            for (Expression part : parts) {
                Answer answer = expression(part, object, depth);
                if (!answer.allowed()) {
                    return combined(rule, false, List.of(answer));
                }
                allowed.add(answer);
            }
            return combined(rule, true, allowed);
        }

        private Answer exclusion(Exclusion rule, ObjectRef object, int depth) {
            Answer base = expression(rule.base(), object, depth);
            if (!base.allowed()) {
                return combined(rule, false, List.of(base));
            }
            List<Answer> all = new ArrayList<>(List.of(base));
            for (Expression part : rule.excluded()) {
                Answer excluded = expression(part, object, depth);
                if (excluded.allowed()) {
                    return combined(rule, false, List.of(excluded));
                }
                if (excluded.assumes() != Answer.NOTHING) {
                    throw new IllegalStateException("The schema lets an exclusion depend on itself: " + rule);
                }
                all.add(excluded);
            }
            return combined(rule, true, all);
        }

        private Answer combined(Expression rule, boolean allowed, List<Answer> because) {
            return new Answer(
                    Explanation.of(
                            rule.toString(),
                            "",
                            allowed,
                            List.of(),
                            because.stream().map(Answer::why).toList()),
                    allowed ? Answer.NOTHING : lowest(because));
        }

        private Answer arrow(Arrow arrow, ObjectRef object, int depth) {
            String question = object + "#" + arrow;
            List<Relationship> parents = relationships.of(new SubjectSet(object, arrow.relation()), limits.sets() + 1);
            if (parents.size() > limits.sets()) {
                throw new LimitExceededException("sets", limits.sets());
            }
            Map<SubjectSet, Relationship> stored = new HashMap<>();
            List<SubjectSet> storedInOrder = new ArrayList<>();
            Map<SubjectSet, Relationship> computed = new LinkedHashMap<>();
            for (Relationship parent : parents) {
                SubjectSet target = new SubjectSet(parent.subject().object(), arrow.target());
                if (schema.member(target) instanceof Relation) {
                    stored.put(target, parent);
                    storedInOrder.add(target);
                } else {
                    computed.put(target, parent);
                }
            }
            LimitExceededException unknown = null;
            List<Answer> denied = new ArrayList<>();
            if (!stored.isEmpty()) {
                try {
                    Answer answer = relations(question, storedInOrder, depth + 1);
                    if (answer.allowed()) {
                        List<Relationship> path = new ArrayList<>(answer.why().path());
                        // The path starts at the parent that grants access. Without one, a parent is the subject
                        // itself.
                        path.addFirst(
                                path.isEmpty()
                                        ? stored.get(subject.set().orElseThrow())
                                        : stored.get(path.getFirst().resource()));
                        return new Answer(answer.why().answering(question, "", path), Answer.NOTHING);
                    }
                    denied.add(answer);
                } catch (LimitExceededException e) {
                    unknown = e;
                }
            }
            for (Map.Entry<SubjectSet, Relationship> target : computed.entrySet()) {
                try {
                    deeper(depth + 1);
                    Answer answer = set(target.getKey(), depth + 1);
                    if (answer.allowed()) {
                        return new Answer(
                                Explanation.of(question, "", true, List.of(target.getValue()), List.of(answer.why())),
                                Answer.NOTHING);
                    }
                    denied.add(answer);
                } catch (LimitExceededException e) {
                    unknown = e;
                }
            }
            if (unknown != null) {
                throw unknown;
            }
            return new Answer(
                    Explanation.of(
                            question,
                            "",
                            false,
                            List.of(),
                            denied.stream()
                                    .map(Answer::why)
                                    .filter(why -> !why.question().equals(question))
                                    .toList()),
                    lowest(denied));
        }

        /**
         * Whether the subject is in one of these sets, which are all stored relations. Goes one level at a time with
         * two queries for all sets of a level, so the shortest path wins. Computed sets on the way are left for the end.
         */
        private Answer relations(String question, List<SubjectSet> starts, int firstDepth) {
            if (starts.stream().anyMatch(this::isSubject)) {
                return new Answer(Explanation.of(question, "", true, List.of(), List.of()), Answer.NOTHING);
            }
            // The relationship that led to each set. A set that was seen before is not visited again.
            Map<SubjectSet, Optional<Relationship>> reachedBy = new HashMap<>();
            starts.forEach(start -> reachedBy.put(start, Optional.empty()));
            Map<Relationship, Integer> computed = new LinkedHashMap<>();
            List<SubjectSet> level = List.copyOf(reachedBy.keySet());
            for (int depth = firstDepth; !level.isEmpty(); depth++) {
                look(level.size());
                deeper(depth);
                Optional<Relationship> last = relationships.naming(level, subject);
                if (last.isPresent()) {
                    return new Answer(
                            Explanation.of(question, "", true, path(last.get(), reachedBy), List.of()), Answer.NOTHING);
                }
                List<SubjectSet> following = new ArrayList<>();
                // One more than allowed shows that there are too many.
                List<Relationship> links = relationships.toSets(level, limits.sets() + 1);
                if (links.size() > limits.sets()) {
                    throw new LimitExceededException("sets", limits.sets());
                }
                for (Relationship link : links) {
                    SubjectSet set = link.subject().set().orElseThrow();
                    if (reachedBy.putIfAbsent(set, Optional.of(link)) != null) {
                        continue;
                    }
                    if (schema.member(set) instanceof Relation) {
                        following.add(set);
                    } else {
                        computed.put(link, depth + 1);
                    }
                }
                level = following;
            }
            return throughPermissions(question, computed, reachedBy);
        }

        private Answer throughPermissions(
                String question, Map<Relationship, Integer> links, Map<SubjectSet, Optional<Relationship>> reachedBy) {
            LimitExceededException unknown = null;
            List<Answer> denied = new ArrayList<>();
            for (Map.Entry<Relationship, Integer> link : links.entrySet()) {
                try {
                    deeper(link.getValue());
                    Answer answer = set(link.getKey().subject().set().orElseThrow(), link.getValue());
                    if (answer.allowed()) {
                        return new Answer(
                                Explanation.of(
                                        question, "", true, path(link.getKey(), reachedBy), List.of(answer.why())),
                                Answer.NOTHING);
                    }
                    denied.add(answer);
                } catch (LimitExceededException e) {
                    unknown = e;
                }
            }
            if (unknown != null) {
                throw unknown;
            }
            return new Answer(
                    Explanation.of(
                            question,
                            "",
                            false,
                            List.of(),
                            denied.stream().map(Answer::why).toList()),
                    lowest(denied));
        }

        private boolean isSubject(SubjectSet set) {
            return subject.set().equals(Optional.of(set));
        }

        private void look(int sets) {
            looked += sets;
            if (looked > limits.sets()) {
                throw new LimitExceededException("sets", limits.sets());
            }
        }

        private void deeper(int depth) {
            if (depth > limits.depth()) {
                throw new LimitExceededException("depth", limits.depth());
            }
        }
    }

    private static Explanation plain(
            SubjectSet set, boolean allowed, List<Relationship> path, List<Explanation> because) {
        return Explanation.of(set.toString(), "", allowed, path, because);
    }

    private static int lowest(List<Answer> answers) {
        return answers.stream().mapToInt(Answer::assumes).min().orElse(Answer.NOTHING);
    }

    private static List<Relationship> path(Relationship last, Map<SubjectSet, Optional<Relationship>> reachedBy) {
        List<Relationship> path = new ArrayList<>();
        Optional<Relationship> step = Optional.of(last);
        while (step.isPresent()) {
            path.addFirst(step.get());
            step = reachedBy.get(step.get().resource());
        }
        return path;
    }
}
