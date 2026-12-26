package dev.wayleave.web;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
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

    record Violation(String field, String message) {}

    @ExceptionHandler
    ResponseEntity<ProblemDetail> failed(Exception e) {
        ProblemDetail problem = Failures.of(e);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(problem.getStatus());
        if (problem.getStatus() == HttpStatus.SERVICE_UNAVAILABLE.value()) {
            response.header(HttpHeaders.RETRY_AFTER, "1");
        }
        return response.body(problem);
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
        return new ResponseEntity<>(Failures.counted(problem), headers, HttpStatus.BAD_REQUEST);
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
            Failures.counted(problem);
        }
        return new ResponseEntity<>(body, headers, status);
    }
}
