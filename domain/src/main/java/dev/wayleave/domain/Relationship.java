package dev.wayleave.domain;

/** A stored fact: the subject has the relation to the object, {@code document:roadmap#viewer@user:anna}. */
public record Relationship(SubjectSet resource, Subject subject) {

    public static Relationship parse(String text) {
        int at = text.indexOf('@');
        int hash = text.indexOf('#');
        if (hash < 0 || at < hash) {
            throw new IllegalArgumentException("A relationship is written as type:id#relation@subject.");
        }
        return new Relationship(
                new SubjectSet(ObjectRef.parse(text.substring(0, hash)), text.substring(hash + 1, at)),
                Subject.parse(text.substring(at + 1)));
    }

    @Override
    public String toString() {
        return resource + "@" + subject;
    }
}
