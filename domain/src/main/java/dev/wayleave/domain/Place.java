package dev.wayleave.domain;

/** A relation or permission of a type, {@code document#view}. */
public record Place(String type, String member) {

    static Place of(SubjectSet set) {
        return new Place(set.object().type(), set.relation());
    }

    @Override
    public String toString() {
        return type + "#" + member;
    }
}
