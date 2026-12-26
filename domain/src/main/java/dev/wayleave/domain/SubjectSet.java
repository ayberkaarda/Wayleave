package dev.wayleave.domain;

/** Everybody who has a relation to an object, for example {@code group:design#member}. */
public record SubjectSet(ObjectRef object, String relation) {

    public SubjectSet {
        Names.name(relation, "relation");
    }

    @Override
    public String toString() {
        return object + "#" + relation;
    }
}
