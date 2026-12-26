package dev.wayleave.web;

import dev.wayleave.domain.LimitExceededException;
import dev.wayleave.domain.SchemaException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.binder.MeterBinder;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionException;
import tools.jackson.databind.json.JsonMapper;

/** Says what went wrong in the same words over HTTP and gRPC. */
public final class Failures {

    private static final Logger LOG = LoggerFactory.getLogger(Failures.class);

    private static final String FAILURES = "wayleave.failures";

    /** Failures of the service, and refusals that somebody may want to see at once. */
    private static final List<String> EXPECTED = List.of(
            "busy",
            "unavailable",
            "state_expired",
            "internal_error",
            "unauthenticated",
            "forbidden",
            "limit_exceeded",
            "invalid_request",
            "invalid_token",
            "invalid_schema",
            "does_not_fit_schema",
            "precondition_failed",
            "schema_changed",
            "cursor_expired");

    private Failures() {}

    public static ProblemDetail of(Exception failure) {
        return counted(problem(failure));
    }

    /** For filters, which answer before anything of Spring MVC is there. */
    public static void write(
            JsonMapper json, HttpServletResponse response, HttpStatus status, String code, String detail)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        json.writeValue(
                response.getOutputStream(), counted(Problems.problem(status, code, status.getReasonPhrase(), detail)));
    }

    /** Each problem that a client gets passes through here once. */
    static ProblemDetail counted(ProblemDetail problem) {
        // Spring Boot adds its registry to the global one, so nobody has to pass it through both APIs.
        Metrics.counter(FAILURES, "code", code(problem)).increment();
        return problem;
    }

    /** A counter that begins with its first failure hides it, because monitoring only sees what is added later. */
    @Component
    static class Zeros implements MeterBinder {

        @Override
        public void bindTo(MeterRegistry registry) {
            for (String code : EXPECTED) {
                registry.counter(FAILURES, "code", code);
            }
        }
    }

    /** What clients can switch on. */
    public static String code(ProblemDetail problem) {
        Map<String, Object> properties = problem.getProperties();
        return properties == null ? "error" : String.valueOf(properties.get("code"));
    }

    private static ProblemDetail problem(Exception failure) {
        return switch (failure) {
            case ApiException e -> Problems.of(e);
            // Not an answer: whether access is granted is unknown, so clients must treat it as "no".
            case LimitExceededException e ->
                Problems.problem(HttpStatus.UNPROCESSABLE_CONTENT, "limit_exceeded", "Limit exceeded", e.getMessage());
            case SchemaException e -> {
                ProblemDetail problem = Problems.problem(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "invalid_schema",
                        "Invalid schema",
                        "The schema cannot be used.");
                problem.setProperty("problems", e.problems());
                yield problem;
            }
            case PessimisticLockingFailureException e -> busy(e);
            case CannotCreateTransactionException e -> busy(e);
            case DataAccessException e -> database(e, e instanceof DataAccessResourceFailureException);
            case TransactionException e -> database(e, false);
            default -> unexpected(failure);
        };
    }

    /** Too many writers on the same rows, or no free connection. The request changed nothing and can be repeated. */
    private static ProblemDetail busy(RuntimeException e) {
        LOG.warn("Request gave up waiting for the database: {}", e.getMessage());
        return Problems.problem(
                HttpStatus.SERVICE_UNAVAILABLE,
                "busy",
                "Busy",
                "The database is busy. Nothing was changed, try again.");
    }

    /** The database is away or too slow. After a write nobody knows whether it happened, so say so. */
    private static ProblemDetail database(RuntimeException e, boolean noConnection) {
        if (SqlStates.LOCK_TIMEOUT.equals(SqlStates.of(e))) {
            return busy(e);
        }
        if (!noConnection && !SqlStates.isOutage(e)) {
            return unexpected(e);
        }
        LOG.warn("The database did not answer: {}", e.getMessage());
        return Problems.problem(
                HttpStatus.SERVICE_UNAVAILABLE,
                "unavailable",
                "Unavailable",
                "The database did not answer. A write may or may not have happened.");
    }

    private static ProblemDetail unexpected(Exception e) {
        LOG.error("Unexpected error", e);
        return Problems.problem(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "internal_error",
                "Internal error",
                "The request could not be completed.");
    }
}
