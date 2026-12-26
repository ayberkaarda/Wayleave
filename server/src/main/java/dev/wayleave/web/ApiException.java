package dev.wayleave.web;

import org.springframework.http.HttpStatus;

/** The request cannot be served for a reason that is not a rule of the schema: a missing or conflicting resource. */
public class ApiException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String detail) {
        super(detail);
        this.status = status;
        this.code = code;
    }

    public static ApiException notFound(String what, Object id) {
        return new ApiException(HttpStatus.NOT_FOUND, "not_found", "There is no " + what + " " + id + ".");
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
