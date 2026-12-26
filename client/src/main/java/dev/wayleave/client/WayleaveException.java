package dev.wayleave.client;

/**
 * There is no answer. Never treat this as "allowed".
 *
 * <p>After a write nobody knows whether it happened unless {@link #status} is between 400 and 499.
 */
public final class WayleaveException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String code;

    WayleaveException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    WayleaveException(String message, Throwable cause) {
        super(message, cause);
        this.status = 0;
        this.code = "no_response";
    }

    /** The HTTP status, or 0 if there was no complete response. */
    public int status() {
        return status;
    }

    /** What is wrong in a form that does not change, for example {@code limit_exceeded}. */
    public String code() {
        return code;
    }
}
