package dev.wayleave.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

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
        return all.stream()
                .filter(one ->
                        sets.contains(one.resource()) && one.subject().set().isPresent())
                .limit(limit)
                .toList();
    }
}
