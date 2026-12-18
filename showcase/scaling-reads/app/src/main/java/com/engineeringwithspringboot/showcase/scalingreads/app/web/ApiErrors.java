package com.engineeringwithspringboot.showcase.scalingreads.app.web;

import com.engineeringwithspringboot.showcase.scalingreads.app.support.Busy;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.ConnectionPool;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.DatabaseErrors;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.InvalidInput;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.NotFound;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.Refused;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedRuntimeException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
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
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.exc.MismatchedInputException;

/**
 * Errors are ProblemDetail (RFC 9457). Spring's {@link ResponseEntityExceptionHandler} turns its own exceptions (bad
 * input, {@code ResponseStatusException}, 404, 405) into ProblemDetail; this subclass also names what was wrong. Bad
 * input answers 400 with an {@code errors} list of {@code {field, message}} (a body field such as {@code price},
 * or a path or query parameter), and the detail repeats it in one line. A refusal by the rules ({@link Refused}) carries
 * its {@code code}, e.g. {@code sku-taken}. A body over the size limit ({@link BodyLimit}) is 413. A database that can't
 * be reached is 503 {@code database-unavailable}; one that answers too late, or that too many requests want at once, is
 * 503 {@code busy}. Redis is never the reason for an error. A 5xx marks the request's span as failed. Anything else is a
 * 500 without its internals.
 */
@RestControllerAdvice
class ApiErrors extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);

    private static final String BUSY = "too many people are asking right now; try again in a moment";

    private final ConnectionPool pool;
    private final Tracer tracer;

    ApiErrors(ConnectionPool pool, Tracer tracer) {
        this.pool = pool;
        this.tracer = tracer;
    }

    /** One invalid input: where it is and what is wrong with it. */
    record FieldProblem(String field, String message) {
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        var errors = ex.getBindingResult().getAllErrors().stream().map(ApiErrors::problem).toList();
        return invalid(ex, errors, headers, request);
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

    /** Unreadable bodies: too large (413), a value of the wrong type (named), or not JSON at all. */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (BodyLimit.exceeded(ex)) {
            var problem = BodyLimit.problem();
            return handleExceptionInternal(ex, problem, headers, HttpStatus.CONTENT_TOO_LARGE, request);
        }
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof MismatchedInputException mismatch && !mismatch.getPath().isEmpty()) {
                var message = mismatch instanceof InvalidFormatException format && format.getValue() instanceof String text
                        && TextInput.problem(text) != null ? TextInput.problem(text) : expected(mismatch.getTargetType());
                return invalid(ex, List.of(new FieldProblem(path(mismatch), message)), headers, request);
            }
        }
        var problem = createProblemDetail(ex, HttpStatus.BAD_REQUEST, "the request body is not valid JSON", null,
                null, request);
        return handleExceptionInternal(ex, problem, headers, HttpStatus.BAD_REQUEST, request);
    }

    @ExceptionHandler(Refused.class)
    ProblemDetail refused(Refused e) {
        var problem = ProblemDetail.forStatusAndDetail(e.code().status(), e.getMessage());
        problem.setTitle(e.code().title());
        problem.setProperty("code", e.code().key());
        return problem;
    }

    @ExceptionHandler(InvalidInput.class)
    ResponseEntity<Object> invalid(InvalidInput e, WebRequest request) {
        return invalid(e, List.of(new FieldProblem(e.field(), e.getMessage())), new HttpHeaders(), request);
    }

    @ExceptionHandler(NotFound.class)
    ProblemDetail notFound(NotFound e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    /** Spring reports a failed query as the first, a transaction that can't begin or commit as the second. */
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<ProblemDetail> database(NestedRuntimeException e, HttpServletRequest request) {
        if (DatabaseErrors.tooSlow(e) || DatabaseErrors.noConnection(e) && pool.complete()) {
            return unavailable("busy", BUSY, e.getMostSpecificCause(), request);
        }
        if (DatabaseErrors.unavailable(e)) {
            return unavailable("database-unavailable", "the database is unavailable", e.getMostSpecificCause(), request);
        }
        return ResponseEntity.internalServerError().body(unexpected(e, request));
    }

    /** Waited in vain for a turn or for a rebuild: too many people, or a database that has stopped answering them. */
    @ExceptionHandler(Busy.class)
    ResponseEntity<ProblemDetail> busy(Busy e, HttpServletRequest request) {
        return pool.complete() ? unavailable("busy", BUSY, e, request)
                : unavailable("database-unavailable", "the database is unavailable", e, request);
    }

    private ResponseEntity<ProblemDetail> unavailable(String code, String detail, Throwable cause,
                                                      HttpServletRequest request) {
        failed(cause, request);
        log.warn("{}: {}", code, cause.getMessage());
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, detail);
        problem.setProperty("code", code);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "2").body(problem);
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception e, HttpServletRequest request) {
        failed(e, request);
        log.error("unexpected error", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "unexpected error; see the logs");
    }

    /** Marks the request's span as failed. A handled exception is an ordinary answer to the tracing, even a 5xx. */
    private void failed(Throwable cause, HttpServletRequest request) {
        ServerHttpObservationFilter.findObservationContext(request).ifPresent(context -> context.setError(cause));
        var span = tracer.currentSpan();
        if (span != null) {
            span.error(cause);
        }
    }

    private ResponseEntity<Object> invalid(Exception ex, List<FieldProblem> errors, HttpHeaders headers,
                                           WebRequest request) {
        var detail = errors.isEmpty() ? "invalid request"
                : errors.stream().map(e -> e.field() + ": " + e.message()).collect(Collectors.joining("; "));
        var problem = createProblemDetail(ex, HttpStatus.BAD_REQUEST, detail, null, null, request);
        problem.setDetail(detail);
        problem.setProperty("errors", errors);
        return handleExceptionInternal(ex, problem, headers, HttpStatus.BAD_REQUEST, request);
    }

    private static FieldProblem problem(ObjectError error) {
        var field = error instanceof FieldError f ? f.getField() : error.getObjectName();
        return new FieldProblem(field, error.getDefaultMessage());
    }

    /** {@code items[2].price}, from Jackson's path to the value it couldn't read. */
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

    private static String expected(Class<?> type) {
        if (type == null) {
            return "has the wrong type";
        }
        if (type == Long.class || type == long.class || type == Integer.class || type == int.class
                || type == Short.class || type == short.class) {
            return "must be a whole number";
        }
        if (Number.class.isAssignableFrom(type)) {
            return "must be a number";
        }
        if (type == Boolean.class || type == boolean.class) {
            return "must be true or false";
        }
        if (type.isEnum() || type == String.class) {
            return "must be a string";
        }
        return "has the wrong type";
    }
}
