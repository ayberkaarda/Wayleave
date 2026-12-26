package dev.wayleave.domain;

import java.util.List;

/**
 * Who is behind a set, and through what.
 *
 * @param of a set, {@code group:design#member}, or a part of the rule of a permission
 * @param kind how the parts combine
 * @param subjects the single objects that are named directly
 * @param parts for an exclusion the first part is the base, the others are taken away from it
 */
public record SubjectTree(String of, Kind kind, List<ObjectRef> subjects, List<SubjectTree> parts) {

    /** How the parts of a tree combine. */
    public enum Kind {
        /** Everybody in one of the parts or named directly. */
        UNION,
        /** Everybody in all of the parts. */
        INTERSECTION,
        /** Everybody in the first part and in none of the others. */
        EXCLUSION,
        /** Shown in full elsewhere in the tree. */
        REPEATED
    }

    public SubjectTree {
        subjects = List.copyOf(subjects);
        parts = List.copyOf(parts);
    }
}
