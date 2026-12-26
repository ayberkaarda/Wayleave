package dev.wayleave.web;

import dev.wayleave.domain.LimitExceededException;
import dev.wayleave.domain.SchemaException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedRuntimeException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Turns every error into an RFC 9457 problem with a stable {@code code} that clients can switch on. */
@RestControllerAdvice
class ProblemHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ProblemHandler.class);

    record Violation(String field, String message) {}

    /** Not an answer: whether access is granted is unknown, so clients must treat it as "no". */
    @ExceptionHandler
    ProblemDetail tooFar(LimitExceededException e) {
        return Problems.problem(HttpStatus.UNPROCESSABLE_CONTENT, "limit_exceeded", "Limit exceeded", e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail invalidSchema(SchemaException e) {
        ProblemDetail problem = Problems.problem(
                HttpStatus.UNPROCESSABLE_CONTENT, "invalid_schema", "Invalid schema", "The schema cannot be used.");
        problem.setProperty("problems", e.problems());
        return problem;
    }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> refused(ApiException e) {
        return ResponseEntity.status(e.status()).body(Problems.of(e));
    }

    /** Too many writers on the same rows, or no free connection. The request changed nothing and can be repeated. */
    @ExceptionHandler({PessimisticLockingFailureException.class, CannotCreateTransactionException.class})
    ResponseEntity<ProblemDetail> busy(RuntimeException e) {
        log.warn("Request gave up waiting for the database: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(Problems.problem(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "busy",
                        "Busy",
                        "The database is busy. Nothing was changed, try again."));
    }

    /** The database is away or too slow. After a write nobody knows whether it happened, so say so. */
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<ProblemDetail> database(NestedRuntimeException e) {
        if (SqlStates.LOCK_TIMEOUT.equals(SqlStates.of(e))) {
            return busy(e);
        }
        if (!(e instanceof DataAccessResourceFailureException) && !SqlStates.isOutage(e)) {
            return ResponseEntity.internalServerError().body(unexpected(e));
        }
        log.warn("The database did not answer: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(Problems.problem(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "unavailable",
                        "Unavailable",
                        "The database did not answer. A write may or may not have happened."));
    }

    @ExceptionHandler
    ProblemDetail unexpected(Exception e) {
        log.error("Unexpected error", e);
        return Problems.problem(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "internal_error",
                "Internal error",
                "The request could not be completed.");
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return invalid(
                e.getBindingResult().getAllErrors().stream()
                        .map(error -> new Violation(
                                error instanceof FieldError field ? field.getField() : error.getObjectName(),
                                error.getDefaultMessage())),
                headers);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return invalid(
                e.getParameterValidationResults().stream()
                        .flatMap(result -> result.getResolvableErrors().stream()
                                .map(error -> new Violation(
                                        result.getMethodParameter().getParameterName(), error.getDefaultMessage()))),
                headers);
    }

    private static ResponseEntity<Object> invalid(Stream<Violation> violations, HttpHeaders headers) {
        List<Violation> sorted = violations
                .sorted(java.util.Comparator.comparing(Violation::field))
                .toList();
        ProblemDetail problem = Problems.problem(
                HttpStatus.BAD_REQUEST, "invalid_request", "Invalid request", "The request has invalid values.");
        problem.setProperty("violations", sorted);
        return new ResponseEntity<>(problem, headers, HttpStatus.BAD_REQUEST);
    }

    /** Problems that Spring creates itself, for example for a malformed body, get a code as well. */
    @Override
    protected ResponseEntity<Object> createResponseEntity(
            Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (body instanceof ProblemDetail problem) {
            Map<String, Object> properties = problem.getProperties();
            if (properties == null || !properties.containsKey("code")) {
                HttpStatus known = HttpStatus.resolve(status.value());
                problem.setProperty(
                        "code", known == null ? "error" : known.name().toLowerCase(Locale.ROOT));
            }
        }
        return new ResponseEntity<>(body, headers, status);
    }
}
