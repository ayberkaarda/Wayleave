package dev.wayleave.domain;

import java.util.List;

/** A schema text that cannot be used. */
public final class SchemaException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Line and column start at 1. */
    public record Problem(int line, int column, String message) {}

    private final transient List<Problem> problems;

    SchemaException(List<Problem> problems) {
        super(problems.toString());
        this.problems = List.copyOf(problems);
    }

    public List<Problem> problems() {
        return problems;
    }
}
