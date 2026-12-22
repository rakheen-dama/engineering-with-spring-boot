package com.engineeringwithspringboot.showcase.strava.companions.web;

import com.engineeringwithspringboot.showcase.strava.companions.support.Refused;
import com.engineeringwithspringboot.showcase.strava.companions.support.Refused.Code;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.filter.ServerHttpObservationFilter;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * Errors are ProblemDetail (RFC 9457), each with a {@code code} and its text (contracts/README.md, "Error codes"). Bad input
 * has {@code errors}: the field and what was expected, never what was sent. Anything unforeseen is a 500 without its
 * internals, and marks the request's span as failed.
 */
@RestControllerAdvice
class ApiErrors extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);

    private final Tracer tracer;

    ApiErrors(Tracer tracer) {
        this.tracer = tracer;
    }

    /** One invalid input: where it is and what is wrong with it. */
    record FieldProblem(String field, String message) {
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return invalid(ex.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldProblem(error.getField(), error.getDefaultMessage())).toList());
    }

    /** Unreadable bodies: too large (413), a field that isn't one or of the wrong type (named), or not JSON at all. */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (BodyLimit.exceeded(ex)) {
            return answer(Code.BODY_TOO_LARGE, Code.BODY_TOO_LARGE.status());
        }
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof JacksonException json && !json.getPath().isEmpty()
                    && json.getPath().getLast().getPropertyName() != null) {
                return invalid(List.of(new FieldProblem(json.getPath().getLast().getPropertyName(),
                        json instanceof UnrecognizedPropertyException ? "is not a field of this request" : "must be a whole number")));
            }
        }
        return invalid(List.of(new FieldProblem("body", "is not the JSON that was expected")));
    }

    /** Spring's own refusals: its texts repeat the path or the method. */
    @Override
    protected ResponseEntity<Object> createResponseEntity(Object body, HttpHeaders headers, HttpStatusCode status,
                                                          WebRequest request) {
        return super.createResponseEntity(problem(Code.of(status.value()), status), headers, status, request);
    }

    @ExceptionHandler(Refused.class)
    ResponseEntity<Object> refused(Refused e) {
        return answer(e.code(), e.code().status());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> unexpected(Exception e, HttpServletRequest request) {
        ServerHttpObservationFilter.findObservationContext(request).ifPresent(context -> context.setError(e));
        var span = tracer.currentSpan();
        if (span != null) {
            span.error(e);
        }
        log.error("unexpected error", e);
        return answer(Code.UNEXPECTED, Code.UNEXPECTED.status());
    }

    private static ResponseEntity<Object> invalid(List<FieldProblem> errors) {
        var problem = problem(Code.INVALID_REQUEST, Code.INVALID_REQUEST.status());
        problem.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(problem);
    }

    private static ResponseEntity<Object> answer(Code code, HttpStatusCode status) {
        return ResponseEntity.status(status).body(problem(code, status));
    }

    private static ProblemDetail problem(Code code, HttpStatusCode status) {
        var problem = ProblemDetail.forStatusAndDetail(status, code.text());
        problem.setProperty("code", code.key());
        return problem;
    }
}
