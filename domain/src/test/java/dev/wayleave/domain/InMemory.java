package dev.wayleave.domain;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

record InMemory(List<Relationship> all) implements Relationships {

    static InMemory of(String... relationships) {
        return new InMemory(
                java.util.Arrays.stream(relationships).map(Relationship::parse).toList());
    }

    @Override
    public Optional<Relationship> naming(Collection<SubjectSet> sets, Subject subject) {
        return all.stream()
                .filter(one -> sets.contains(one.resource()) && one.subject().equals(subject))
                .findFirst();
    }

    @Override
    public List<Relationship> toSets(Collection<SubjectSet> sets, int limit) {
        Set<Subject> found = new HashSet<>();
        return all.stream()
                .filter(one -> sets.contains(one.resource()))
                .filter(one -> one.subject().set().isPresent() && found.add(one.subject()))
                .limit(limit)
                .toList();
    }

    @Override
    public List<Relationship> of(SubjectSet set, int limit) {
        return all.stream()
                .filter(one -> one.resource().equals(set))
                .limit(limit)
                .toList();
    }

    @Override
    public List<Relationship> of(Collection<Place> relations, Collection<Subject> subjects, int limit) {
        return all.stream()
                .filter(one -> relations.contains(Place.of(one.resource())) && subjects.contains(one.subject()))
                .limit(limit)
                .toList();
    }

    @Override
    public List<ObjectRef> singles(Collection<SubjectSet> sets, String type, int limit) {
        return all.stream()
                .filter(one ->
                        sets.contains(one.resource()) && one.subject().set().isEmpty())
                .map(one -> one.subject().object())
                .filter(one -> one.type().equals(type))
                .distinct()
                .limit(limit)
                .toList();
    }

    @Override
    public List<Relationship> of(Collection<SubjectSet> sets, int limit) {
        return all.stream()
                .filter(one -> sets.contains(one.resource()))
                .limit(limit)
                .toList();
    }
}
