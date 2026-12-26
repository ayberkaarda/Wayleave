package dev.wayleave.domain;

/** A check that went too far. Whether access is granted is not known, so nobody may treat this as an answer. */
public final class LimitExceededException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public LimitExceededException(String limit, int value) {
        super("This needs more than %d %s.".formatted(value, limit));
    }
}
