package dev.wayleave.relationships;

import dev.wayleave.domain.ObjectRef;
import dev.wayleave.domain.Place;
import dev.wayleave.domain.Relationship;
import dev.wayleave.domain.Relationships;
import dev.wayleave.domain.Subject;
import dev.wayleave.domain.SubjectSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Everything that one check can read, in memory. For each set it either knows all that a question needs or asks the
 * database, so it can be slower than expected, but never wrong.
 */
final class Surroundings implements Relationships {

    private static final Comparator<Subject> ORDER = Comparator.<Subject, String>comparing(
                    subject -> subject.object().type())
            .thenComparing(subject -> subject.object().id())
            .thenComparing(subject -> subject.set().map(SubjectSet::relation).orElse(""));

    private final Subject subject;
    private final Relationships database;
    /** Sets whose sets are known, and with them whether they name the subject. */
    private final Map<SubjectSet, Set<Relationship>> sets = new HashMap<>();
    /** Sets of which everything is known. */
    private final Map<SubjectSet, Set<Relationship>> all = new HashMap<>();

    private final Map<SubjectSet, Relationship> naming = new HashMap<>();

    Surroundings(Subject subject, Relationships database) {
        this.subject = subject;
        this.database = database;
    }

    // The rows can come in any order, and twice if two questions lead to the same relation.

    /** All sets in {@code set} will be added, and the subject if it is there. */
    void knowsSets(SubjectSet set) {
        sets.putIfAbsent(set, new LinkedHashSet<>());
    }

    /** Everything in {@code set} will be added. */
    void knowsAll(SubjectSet set) {
        all.putIfAbsent(set, new LinkedHashSet<>());
    }

    void addSet(Relationship link) {
        sets.computeIfAbsent(link.resource(), set -> new LinkedHashSet<>()).add(link);
    }

    void addNaming(Relationship last) {
        naming.put(last.resource(), last);
    }

    void addAny(Relationship one) {
        all.computeIfAbsent(one.resource(), set -> new LinkedHashSet<>()).add(one);
    }

    @Override
    public Optional<Relationship> naming(Collection<SubjectSet> wanted, Subject who) {
        if (!who.equals(subject) || !sets.keySet().containsAll(wanted)) {
            return database.naming(wanted, who);
        }
        return wanted.stream().filter(naming::containsKey).findFirst().map(naming::get);
    }

    @Override
    public List<Relationship> toSets(Collection<SubjectSet> wanted, int limit) {
        if (!sets.keySet().containsAll(wanted)) {
            return database.toSets(wanted, limit);
        }
        Map<Subject, Relationship> found = new TreeMap<>(ORDER);
        for (SubjectSet set : wanted) {
            sets.get(set).forEach(link -> found.putIfAbsent(link.subject(), link));
        }
        return found.values().stream().limit(limit).toList();
    }

    @Override
    public List<Relationship> of(SubjectSet set, int limit) {
        Set<Relationship> known = all.get(set);
        return known == null
                ? database.of(set, limit)
                : known.stream()
                        .sorted(Comparator.comparing(Relationship::subject, ORDER))
                        .limit(limit)
                        .toList();
    }

    @Override
    public List<Relationship> of(Collection<Place> relations, Collection<Subject> subjects, int limit) {
        return database.of(relations, subjects, limit);
    }

    @Override
    public List<Relationship> of(Collection<SubjectSet> wanted, int limit) {
        return database.of(wanted, limit);
    }

    @Override
    public List<ObjectRef> singles(Collection<SubjectSet> wanted, String type, int limit) {
        return database.singles(wanted, type, limit);
    }
}
