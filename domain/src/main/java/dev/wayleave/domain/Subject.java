package dev.wayleave.domain;

import java.util.Optional;

/** Who a relationship is about: one object, or everybody in a set. */
public sealed interface Subject {

    ObjectRef object();

    /** The set, or empty for a single object. */
    Optional<SubjectSet> set();

    record One(ObjectRef object) implements Subject {
        @Override
        public Optional<SubjectSet> set() {
            return Optional.empty();
        }

        @Override
        public String toString() {
            return object.toString();
        }
    }

    record Everybody(SubjectSet in) implements Subject {
        @Override
        public ObjectRef object() {
            return in.object();
        }

        @Override
        public Optional<SubjectSet> set() {
            return Optional.of(in);
        }

        @Override
        public String toString() {
            return in.toString();
        }
    }

    /** Reads {@code user:anna} or {@code group:design#member}. */
    static Subject parse(String text) {
        int hash = text.indexOf('#');
        return hash < 0
                ? new One(ObjectRef.parse(text))
                : new Everybody(new SubjectSet(ObjectRef.parse(text.substring(0, hash)), text.substring(hash + 1)));
    }
}
