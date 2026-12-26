package dev.wayleave.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Finds out whether a subject is in a set, directly or through other sets. */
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

    /**
     * The answer.
     *
     * @param path the relationships that grant access, from the resource to the subject; empty if access is denied, or
     *     if the subject is the asked set itself
     */
    public record Result(boolean allowed, List<Relationship> path) {
        public Result {
            path = List.copyOf(path);
        }
    }

    private final Relationships relationships;
    private final Limits limits;

    public Check(Relationships relationships, Limits limits) {
        this.relationships = relationships;
        this.limits = limits;
    }

    /**
     * Walks from the set towards the subject, one level at a time, so the shortest path wins.
     *
     * @throws LimitExceededException if the answer is not known within the limits
     */
    public Result check(SubjectSet resource, Subject subject) {
        if (subject.set().equals(Optional.of(resource))) {
            return new Result(true, List.of());
        }
        // The relationship that led to each set. A set that was seen before is not visited again, which ends cycles.
        Map<SubjectSet, Optional<Relationship>> reachedBy = new HashMap<>();
        reachedBy.put(resource, Optional.empty());
        List<SubjectSet> level = List.of(resource);
        for (int depth = 1; !level.isEmpty(); depth++) {
            if (depth > limits.depth()) {
                throw new LimitExceededException("depth", limits.depth());
            }
            Optional<Relationship> last = relationships.naming(level, subject);
            if (last.isPresent()) {
                return new Result(true, path(last.get(), reachedBy));
            }
            // One more than allowed shows that there are too many.
            List<Relationship> links = relationships.toSets(level, limits.sets() + 1);
            if (links.size() > limits.sets()) {
                throw new LimitExceededException("sets", limits.sets());
            }
            List<SubjectSet> following = new ArrayList<>();
            for (Relationship link : links) {
                SubjectSet set = link.subject().set().orElseThrow();
                if (reachedBy.putIfAbsent(set, Optional.of(link)) == null) {
                    following.add(set);
                }
            }
            if (reachedBy.size() > limits.sets()) {
                throw new LimitExceededException("sets", limits.sets());
            }
            level = following;
        }
        return new Result(false, List.of());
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
