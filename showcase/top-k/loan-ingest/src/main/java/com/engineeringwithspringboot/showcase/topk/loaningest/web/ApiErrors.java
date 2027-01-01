package com.engineeringwithspringboot.showcase.topk.loaningest.web;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.InvalidInput;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.InvalidInput.Problem;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused.Code;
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
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.filter.ServerHttpObservationFilter;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.core.TokenStreamContext;
import tools.jackson.core.exc.InputCoercionException;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * Errors are ProblemDetail (RFC 9457), each with a {@code code} and the text that contracts/README.md gives it. Bad input has
 * an {@code errors} list of {@code {field, message}}: the field and what was expected, never what was sent. A 5xx marks the
 * request's span as failed.
 */
@RestControllerAdvice
class ApiErrors extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);
    /** How Jackson's text begins: it has no exception of its own for a field that is there twice. */
    private static final String TWICE = "Duplicate Object property";

    private final Tracer tracer;

    ApiErrors(Tracer tracer) {
        this.tracer = tracer;
    }

    @ExceptionHandler(Refused.class)
    ResponseEntity<ProblemDetail> refused(Refused e, HttpServletRequest request) {
        var answer = answer(e.code(), e.getCause() == null ? e : e.getCause(), request);
        e.properties().forEach(answer.getBody()::setProperty);
        return answer;
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception e, HttpServletRequest request) {
        log.error("unexpected error", e);
        return answer(Code.UNEXPECTED, e, request);
    }

    @ExceptionHandler(InvalidInput.class)
    ResponseEntity<Object> invalid(InvalidInput e, WebRequest request) {
        return invalid(e, e.problems(), new HttpHeaders(), request);
    }

    /** Unreadable bodies: too large, a field that isn't one or of the wrong type, or not JSON at all. */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (BodyLimit.exceeded(ex)) {
            return handleExceptionInternal(ex, Problems.of(Code.BODY_TOO_LARGE), headers, Code.BODY_TOO_LARGE.status(), request);
        }
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof MismatchedInputException mismatch && !mismatch.getPath().isEmpty()) {
                return invalid(ex, List.of(new Problem(path(mismatch), message(mismatch))), headers, request);
            }
            if (cause instanceof InputCoercionException number && !number.getPath().isEmpty()) {
                return invalid(ex, List.of(new Problem(path(number), "is out of range")), headers, request);
            }
            if (cause instanceof StreamReadException twice && twice.getOriginalMessage().startsWith(TWICE)) {
                return invalid(ex, List.of(new Problem(path(twice.processor().streamReadContext()), "is there more than once")), headers, request);
            }
        }
        return invalid(ex, List.of(new Problem("body", "must be JSON as the API describes it")), headers, request);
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

    private ResponseEntity<ProblemDetail> answer(Code code, Throwable cause, HttpServletRequest request) {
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

    private ResponseEntity<Object> invalid(Exception ex, List<Problem> errors, HttpHeaders headers, WebRequest request) {
        var problem = Problems.of(Code.INVALID_REQUEST);
        problem.setProperty("errors", errors);
        return handleExceptionInternal(ex, problem, headers, Code.INVALID_REQUEST.status(), request);
    }

    /** {@code loans[2].titleId}, from Jackson's path to the value it couldn't read. */
    private static String path(JacksonException e) {
        var path = new StringBuilder();
        for (var ref : e.getPath()) {
            if (ref.getPropertyName() != null) {
                path.append(path.isEmpty() ? "" : ".").append(ref.getPropertyName());
            } else if (ref.getIndex() >= 0) {
                path.append('[').append(ref.getIndex()).append(']');
            }
        }
        return path.toString();
    }

    /** The same, from where the parser stands: a field's name that is there twice is noticed before anything is read into it. */
    private static String path(TokenStreamContext place) {
        if (place.inRoot()) {
            return "";
        }
        var before = path(place.getParent());
        return place.inArray() ? before + "[" + place.getCurrentIndex() + "]" : before + (before.isEmpty() ? "" : ".") + place.currentName();
    }

    private static String message(MismatchedInputException mismatch) {
        return mismatch instanceof UnrecognizedPropertyException ? "is not a field of this request" : "has the wrong type";
    }
}
