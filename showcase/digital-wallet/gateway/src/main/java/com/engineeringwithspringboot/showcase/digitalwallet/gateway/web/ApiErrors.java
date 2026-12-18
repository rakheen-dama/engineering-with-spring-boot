package com.engineeringwithspringboot.showcase.digitalwallet.gateway.web;

import com.engineeringwithspringboot.showcase.digitalwallet.gateway.support.InvalidInput;
import com.engineeringwithspringboot.showcase.digitalwallet.gateway.support.NotFound;
import com.engineeringwithspringboot.showcase.digitalwallet.gateway.support.Refused;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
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
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * Errors are ProblemDetail (RFC 9457), each with a {@code code} (contracts/README.md, "Error codes"). Bad input is 400
 * {@code invalid-request} with an {@code errors} list of {@code {field, message}}, and the detail repeats it in one
 * line. A refusal by the rules ({@link Refused}) carries its own code. A 5xx marks the request's span as failed. Anything
 * else is a 500 without its internals. This is for the gateway's own endpoints; what a service answered passes through
 * unchanged, and one that didn't answer is {@link UpstreamErrors}'.
 * <p>
 * A message names the field and what was expected, never the value that was sent: it may be what a customer typed.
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

    /** Unreadable bodies: a field that isn't one or of the wrong type (named), or not JSON at all. */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof MismatchedInputException mismatch && !mismatch.getPath().isEmpty()) {
                return invalid(ex, List.of(new FieldProblem(path(mismatch), message(mismatch))), headers, request);
            }
        }
        var problem = problem(HttpStatus.BAD_REQUEST, "invalid-request", "the request body is not valid JSON");
        return handleExceptionInternal(ex, problem, headers, HttpStatus.BAD_REQUEST, request);
    }

    /** Every problem leaves with a code: its own, or the one its status stands for, and then not with Spring's text. */
    @Override
    protected ResponseEntity<Object> createResponseEntity(Object body, HttpHeaders headers, HttpStatusCode status,
                                                          WebRequest request) {
        if (body instanceof ProblemDetail problem
                && (problem.getProperties() == null || !problem.getProperties().containsKey("code"))) {
            problem.setProperty("code", code(status.value()));
            switch (status.value()) {                    // Spring's repeat the path or the method
                case 404 -> problem.setDetail("there is nothing at this address");
                case 405 -> problem.setDetail("this address doesn't take this method");
                default -> { }
            }
        }
        return super.createResponseEntity(body, headers, status, request);
    }

    private static String code(int status) {
        return switch (status) {
            case 404 -> "not-found";
            case 405 -> "method-not-allowed";
            case 413 -> "body-too-large";
            case 415 -> "unsupported-media-type";
            case 503 -> "busy";
            default -> status < 500 ? "invalid-request" : "unexpected";
        };
    }

    @ExceptionHandler(Refused.class)
    ResponseEntity<ProblemDetail> refused(Refused e) {
        var problem = problem(e.code().status(), e.code().key(), e.getMessage());
        problem.setTitle(e.code().title());
        e.properties().forEach(problem::setProperty);
        var answer = ResponseEntity.status(e.code().status());
        if (e.code() == Refused.Code.BUSY) {
            answer.header(HttpHeaders.RETRY_AFTER, "1");
        }
        return answer.body(problem);
    }

    @ExceptionHandler(InvalidInput.class)
    ResponseEntity<Object> invalid(InvalidInput e, WebRequest request) {
        return invalid(e, List.of(new FieldProblem(e.field(), e.getMessage())), new HttpHeaders(), request);
    }

    /** A query that isn't percent-encoded UTF-8: Tomcat finds out when a route reads it. */
    @ExceptionHandler(InvalidParameterException.class)
    ProblemDetail unreadableQuery() {
        return problem(HttpStatus.BAD_REQUEST, "invalid-request", "the query can't be decoded");
    }

    @ExceptionHandler(NotFound.class)
    ProblemDetail notFound(NotFound e) {
        return problem(HttpStatus.NOT_FOUND, "not-found", e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception e, HttpServletRequest request) {
        failed(e, request);
        log.error("unexpected error", e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "unexpected", "unexpected error; see the logs");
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
        var problem = problem(HttpStatus.BAD_REQUEST, "invalid-request", detail);
        problem.setProperty("errors", errors);
        return handleExceptionInternal(ex, problem, headers, HttpStatus.BAD_REQUEST, request);
    }

    private static ProblemDetail problem(HttpStatus status, String code, String detail) {
        var problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("code", code);
        return problem;
    }

    private static FieldProblem problem(ObjectError error) {
        var field = error instanceof FieldError f ? f.getField() : error.getObjectName();
        return new FieldProblem(field, error.getDefaultMessage());
    }

    /** {@code items[2].amount}, from Jackson's path to the value it couldn't read. */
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
        if (mismatch instanceof UnrecognizedPropertyException) {
            return "is not a field of this request";
        }
        if (mismatch instanceof InvalidFormatException format && format.getValue() instanceof String text
                && TextInput.problem(text) != null) {
            return TextInput.problem(text);
        }
        var type = mismatch.getTargetType();
        if (type == null) {
            return "has the wrong type";
        }
        if (type == Long.class || type == long.class || type == Integer.class || type == int.class) {
            return "must be a whole number";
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
