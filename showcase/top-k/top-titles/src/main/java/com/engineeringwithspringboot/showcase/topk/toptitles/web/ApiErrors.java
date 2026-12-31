package com.engineeringwithspringboot.showcase.topk.toptitles.web;

import com.engineeringwithspringboot.showcase.topk.toptitles.redis.Redis;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Refused;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Refused.Code;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.filter.ServerHttpObservationFilter;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Errors are ProblemDetail (RFC 9457), each with a {@code code} and the text that contracts/README.md gives it. Bad input has
 * an {@code errors} list of {@code {field, message}}: the field and what was expected, never what was sent. A 5xx marks the
 * request's span as failed.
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

    @ExceptionHandler(Refused.class)
    ResponseEntity<ProblemDetail> refused(Refused e, HttpServletRequest request) {
        return answer(e.code(), e, request);
    }

    /** Redis said so in the log already, once. */
    @ExceptionHandler(Redis.Away.class)
    ResponseEntity<ProblemDetail> unavailable(Redis.Away e, HttpServletRequest request) {
        return answer(Code.FIGURES_UNAVAILABLE, e, request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception e, HttpServletRequest request) {
        log.error("unexpected error", e);
        return answer(Code.UNEXPECTED, e, request);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        var errors = new ArrayList<FieldProblem>();
        for (var result : ex.getParameterValidationResults()) {
            var name = result.getMethodParameter().getParameterName();
            result.getResolvableErrors().forEach(e -> errors.add(new FieldProblem(name, e.getDefaultMessage())));
        }
        return invalid(ex, errors, headers, request);
    }

    /** A path variable or a parameter of the wrong type. */
    @Override
    protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        return invalid(ex, List.of(new FieldProblem(ex.getPropertyName(), "has the wrong type")), headers, request);
    }

    /** What Spring answers by itself leaves with our code and text too: its own repeat the path, the method or the type. */
    @Override
    protected ResponseEntity<Object> createResponseEntity(Object body, HttpHeaders headers, HttpStatusCode status,
                                                          WebRequest request) {
        if (body instanceof ProblemDetail problem && (problem.getProperties() == null || !problem.getProperties().containsKey("code"))) {
            var code = code(status.value());
            if (code.retryAfter() > 0) {
                headers.set(HttpHeaders.RETRY_AFTER, Integer.toString(code.retryAfter()));
            }
            return super.createResponseEntity(Problems.of(code), headers, code.status(), request);
        }
        return super.createResponseEntity(body, headers, status, request);
    }

    private static Code code(int status) {
        return switch (status) {
            case 404 -> Code.NOT_FOUND;
            case 405 -> Code.METHOD_NOT_ALLOWED;
            case 413 -> Code.BODY_TOO_LARGE;
            case 415 -> Code.UNSUPPORTED_MEDIA_TYPE;
            case 503 -> Code.BUSY;
            default -> status < 500 ? Code.INVALID_REQUEST : Code.UNEXPECTED;
        };
    }

    private ResponseEntity<ProblemDetail> answer(Code code, Exception cause, HttpServletRequest request) {
        if (code.status().is5xxServerError()) {
            failed(cause, request);
        }
        var answer = ResponseEntity.status(code.status());
        if (code.retryAfter() > 0) {
            answer.header(HttpHeaders.RETRY_AFTER, Integer.toString(code.retryAfter()));
        }
        return answer.body(Problems.of(code));
    }

    /** A handled exception is an ordinary answer to the tracing, even a 5xx. */
    private void failed(Throwable cause, HttpServletRequest request) {
        ServerHttpObservationFilter.findObservationContext(request).ifPresent(context -> context.setError(cause));
        var span = tracer.currentSpan();
        if (span != null) {
            span.error(cause);
        }
    }

    private ResponseEntity<Object> invalid(Exception ex, List<FieldProblem> errors, HttpHeaders headers, WebRequest request) {
        var problem = Problems.of(Code.INVALID_REQUEST);
        problem.setProperty("errors", errors);
        return handleExceptionInternal(ex, problem, headers, Code.INVALID_REQUEST.status(), request);
    }
}
