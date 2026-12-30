package com.engineeringwithspringboot.showcase.uber.ride.web;

import com.engineeringwithspringboot.showcase.uber.ride.support.DatabaseErrors;
import com.engineeringwithspringboot.showcase.uber.ride.support.DatabaseLog;
import com.engineeringwithspringboot.showcase.uber.ride.support.InvalidInput;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused.Code;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.NestedRuntimeException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.filter.ServerHttpObservationFilter;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.core.exc.InputCoercionException;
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

    private final Tracer tracer;
    private final DatabaseLog databaseLog;

    ApiErrors(Tracer tracer, DatabaseLog databaseLog) {
        this.tracer = tracer;
        this.databaseLog = databaseLog;
    }

    /** One invalid input: where it is and what is wrong with it. */
    record FieldProblem(String field, String message) {
    }

    @ExceptionHandler(Refused.class)
    ResponseEntity<ProblemDetail> refused(Refused e, HttpServletRequest request) {
        var answer = answer(e.code(), e, request);
        e.properties().forEach(answer.getBody()::setProperty);
        return answer;
    }

    /**
     * Spring reports a failed query as the first, a transaction that can't begin or commit as the second. The log has one line
     * about a database that is away ({@link DatabaseLog}).
     */
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<ProblemDetail> database(NestedRuntimeException e, HttpServletRequest request) {
        if (DatabaseErrors.tooSlow(e)) {
            log.warn("busy: {}", e.getMostSpecificCause().getMessage());
            return answer(Code.BUSY, e, request);
        }
        if (DatabaseErrors.unavailable(e)) {
            databaseLog.failed(e);
            return answer(Code.DATABASE_UNAVAILABLE, e, request);
        }
        return unexpected(e, request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception e, HttpServletRequest request) {
        log.error("unexpected error", e);
        return answer(Code.UNEXPECTED, e, request);
    }

    @ExceptionHandler(InvalidInput.class)
    ResponseEntity<Object> invalid(InvalidInput e, WebRequest request) {
        return invalid(e, List.of(new FieldProblem(e.field(), e.getMessage())), new HttpHeaders(), request);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return invalid(ex, ex.getBindingResult().getAllErrors().stream().map(ApiErrors::problem).toList(), headers, request);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        var errors = new ArrayList<FieldProblem>();
        for (var result : ex.getParameterValidationResults()) {
            if (result instanceof ParameterErrors body) {
                body.getAllErrors().forEach(e -> errors.add(problem(e)));
            } else {
                var name = result.getMethodParameter().getParameterName();
                result.getResolvableErrors().forEach(e -> errors.add(new FieldProblem(name, e.getDefaultMessage())));
            }
        }
        return invalid(ex, errors, headers, request);
    }

    /** A path variable or a parameter of the wrong type. */
    @Override
    protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        return invalid(ex, List.of(new FieldProblem(ex.getPropertyName(), "has the wrong type")), headers, request);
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
                return invalid(ex, List.of(new FieldProblem(path(mismatch), message(mismatch))), headers, request);
            }
            if (cause instanceof InputCoercionException number && !number.getPath().isEmpty()) {
                return invalid(ex, List.of(new FieldProblem(path(number), "is out of range")), headers, request);
            }
        }
        return invalid(ex, List.of(new FieldProblem("body", "must be JSON as the API describes it")), headers, request);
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

    private static FieldProblem problem(ObjectError error) {
        var field = error instanceof FieldError f ? f.getField() : error.getObjectName();
        return new FieldProblem(field, error.getDefaultMessage());
    }

    /** {@code points.lat[2]}, from Jackson's path to the value it couldn't read. */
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

    private static String message(MismatchedInputException mismatch) {
        return mismatch instanceof UnrecognizedPropertyException ? "is not a field of this request" : "has the wrong type";
    }
}
