package dev.wayleave.domain;

import java.util.regex.Pattern;

/** What names and IDs may look like. */
final class Names {

    static final int MAX_NAME = 64;
    static final int MAX_ID = 256;

    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0," + (MAX_NAME - 1) + "}");

    /** No colon, hash or at sign, because they separate the parts of a relationship. */
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_.+=/|-]{1," + MAX_ID + "}");

    private Names() {}

    static String name(String value, String what) {
        if (!NAME.matcher(value).matches()) {
            throw new IllegalArgumentException(
                    "The %s must be lower case letters, digits and underscores, starting with a letter, at most %d characters."
                            .formatted(what, MAX_NAME));
        }
        return value;
    }

    static String id(String value) {
        if (!ID.matcher(value).matches()) {
            throw new IllegalArgumentException(
                    "An ID must have 1 to %d letters, digits or characters of _.+=/|-".formatted(MAX_ID));
        }
        return value;
    }
}
