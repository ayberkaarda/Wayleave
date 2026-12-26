package dev.wayleave.relationships;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The place of a relationship in the order of creation: the write that created it and its place in that write. */
record Cursor(long revision, int position) {

    static final String FORMAT = "([0-9]{1,18})-([0-9]{1,9})";
    static final Cursor START = new Cursor(0, 0);

    private static final Pattern PATTERN = Pattern.compile(FORMAT);

    static Cursor parse(String text) {
        Matcher matcher = PATTERN.matcher(text);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Not a cursor");
        }
        return new Cursor(Long.parseLong(matcher.group(1)), Integer.parseInt(matcher.group(2)));
    }

    @Override
    public String toString() {
        return revision + "-" + position;
    }
}
