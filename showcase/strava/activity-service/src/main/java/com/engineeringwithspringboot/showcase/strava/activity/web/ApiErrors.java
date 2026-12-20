package com.engineeringwithspringboot.showcase.strava.activity.web;

import com.engineeringwithspringboot.showcase.strava.activity.support.DatabaseErrors;
import com.engineeringwithspringboot.showcase.strava.activity.support.InvalidInput;
import com.engineeringwithspringboot.showcase.strava.activity.support.Refused;
import com.engineeringwithspringboot.showcase.strava.activity.support.Refused.Code;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.MethodParameter;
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
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.filter.ServerHttpObservationFilter;
import org.springframework.web.util.DisconnectedClientHelper;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.core.exc.InputCoercionException;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * Errors are ProblemDetail (RFC 9457), each with a {@code code} and its text ({@link Code}). Bad input also has an
 * {@code errors} list of {@code {field, message}}. A database that can't be reached is 503 {@code database-unavailable}, one
 * that answers too late 503 {@code busy}. A 5xx marks the request's span as failed. Anything else is a 500 without its
 * internals.
 * <p>
 * A message names the field and what was expected, never the value that was sent: it may be what somebody typed.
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
                var name = name(result.getMethodParameter());
                result.getResolvableErrors().forEach(e -> errors.add(new FieldProblem(name, e.getDefaultMessage())));
            }
        }
        return invalid(ex, errors, headers, request);
    }

    /** A required header that isn't there is named, like any other input that is wrong. */
    @Override
    protected ResponseEntity<Object> handleServletRequestBindingException(ServletRequestBindingException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return ex instanceof MissingRequestHeaderException missing
                ? invalid(ex, List.of(new FieldProblem(missing.getHeaderName(), "is required")), headers, request)
                : super.handleServletRequestBindingException(ex, headers, status, request);
    }

    /** A path variable or a parameter of the wrong type. Spring's own answer would quote the value. */
    @Override
    protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        return invalid(ex, List.of(new FieldProblem(ex.getPropertyName(), "has the wrong type")), headers, request);
    }

    /** Unreadable bodies: too large (413), a field that isn't one or of the wrong type (named), or not JSON at all. */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (BodyLimit.exceeded(ex)) {
            return handleExceptionInternal(ex, problem(Code.BODY_TOO_LARGE), headers, Code.BODY_TOO_LARGE.status(), request);
        }
        if (brokeOff(ex)) {
            return null;                                  // the phone is gone, with its signal: nobody hears an answer, and it is no fault
        }
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof MismatchedInputException mismatch && !mismatch.getPath().isEmpty()) {
                return invalid(ex, List.of(new FieldProblem(path(mismatch), message(mismatch))), headers, request);
            }
            if (cause instanceof InputCoercionException number && !number.getPath().isEmpty()) {
                return invalid(ex, List.of(new FieldProblem(path(number), "is out of range")), headers, request);
            }
        }
        return invalid(ex, List.of(new FieldProblem("body", "must be the JSON that this address takes")), headers, request);
    }

    private static boolean brokeOff(Throwable ex) {
        for (var cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof IOException) {
                return true;
            }
        }
        return false;
    }

    /** Every problem leaves with a code and our text: Spring's repeat the path, the method or the type. */
    @Override
    protected ResponseEntity<Object> createResponseEntity(Object body, HttpHeaders headers, HttpStatusCode status,
                                                          WebRequest request) {
        if (body instanceof ProblemDetail problem
                && (problem.getProperties() == null || !problem.getProperties().containsKey("code"))) {
            var code = Code.ofStatus(status.value());
            problem.setDetail(code.text());
            problem.setProperty("code", code.key());
        }
        return super.createResponseEntity(body, headers, status, request);
    }

    @ExceptionHandler(Refused.class)
    ResponseEntity<ProblemDetail> refused(Refused e, HttpServletRequest request) {
        if (e.code().status().is5xxServerError()) {
            failed(e, request);
        }
        var answer = answer(e.code());
        e.properties().forEach(answer.getBody()::setProperty);
        return answer;
    }

    @ExceptionHandler(InvalidInput.class)
    ResponseEntity<Object> invalid(InvalidInput e, WebRequest request) {
        return invalid(e, List.of(new FieldProblem(e.field(), e.getMessage())), new HttpHeaders(), request);
    }

    /** Spring reports a failed query as the first, a transaction that can't begin or commit as the second. */
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<ProblemDetail> database(NestedRuntimeException e, HttpServletRequest request) {
        if (DatabaseErrors.tooSlow(e)) {
            failed(e, request);
            log.warn("busy: {}", e.getMostSpecificCause().getMessage());
            return answer(Code.BUSY);
        }
        if (DatabaseErrors.unavailable(e)) {
            failed(e, request);                          // the log has one line about it, from the relay
            return answer(Code.DATABASE_UNAVAILABLE);
        }
        return unexpected(e, request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception e, HttpServletRequest request) {
        if (DisconnectedClientHelper.isClientDisconnectedException(e)) {
            return null;                                 // nobody is there to be answered
        }
        failed(e, request);
        log.error("unexpected error", e);
        return answer(Code.UNEXPECTED);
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
        var problem = problem(Code.INVALID_REQUEST);
        problem.setProperty("errors", errors);
        return handleExceptionInternal(ex, problem, headers, HttpStatus.BAD_REQUEST, request);
    }

    private static ResponseEntity<ProblemDetail> answer(Code code) {
        var answer = ResponseEntity.status(code.status());
        if (code.status() == HttpStatus.SERVICE_UNAVAILABLE) {
            answer.header(HttpHeaders.RETRY_AFTER, Answers.RETRY_AFTER);
        }
        return answer.body(problem(code));
    }

    private static ProblemDetail problem(Code code) {
        var problem = ProblemDetail.forStatusAndDetail(code.status(), code.text());
        problem.setProperty("code", code.key());
        return problem;
    }

    /** As the client wrote it: a header's name isn't the Java parameter's. */
    private static String name(MethodParameter parameter) {
        var header = parameter.getParameterAnnotation(RequestHeader.class);
        return header == null ? parameter.getParameterName() : header.value();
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
        if (type.isEnum()) {
            return "must be one of " + String.join(", ", Stream.of(type.getEnumConstants()).map(Object::toString).toList());
        }
        if (type == Instant.class) {
            return TextInput.NOT_A_TIME;
        }
        if (type == String.class) {
            return "must be a string";
        }
        return "has the wrong type";
    }
}
