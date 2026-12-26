package dev.wayleave.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** One fixed state of the relationships of a tenant. Every call reads the same state. */
public interface Relationships {

    /** A relationship from one of the sets to exactly this subject, if there is one. */
    Optional<Relationship> naming(Collection<SubjectSet> sets, Subject subject);

    /**
     * The sets that the given sets refer to, each with one relationship that leads to it, at most {@code limit} of them.
     */
    List<Relationship> toSets(Collection<SubjectSet> sets, int limit);

    /** The relationships of these relations that name one of the subjects, at most {@code limit} of them. */
    List<Relationship> of(Collection<Place> relations, Collection<Subject> subjects, int limit);

    /** All relationships of the sets, at most {@code limit} of them. */
    List<Relationship> of(Collection<SubjectSet> sets, int limit);

    /** The single objects of a type that the sets name directly, at most {@code limit}. Several sets can name the same. */
    List<ObjectRef> singles(Collection<SubjectSet> sets, String type, int limit);

    /** All relationships of one set in a stable order, at most {@code limit} of them. */
    List<Relationship> of(SubjectSet set, int limit);
}
