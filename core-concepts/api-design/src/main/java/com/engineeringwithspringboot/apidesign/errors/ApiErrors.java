package com.engineeringwithspringboot.apidesign.errors;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.accept.InvalidApiVersionException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Every failure in the MVC layer, ours and Spring's, comes through here and is rendered by the {@link ErrorStyle}
 * the request asked for. Failures in the security filters (401, 403) go through {@link SecurityErrors}.
 */
@RestControllerAdvice
class ApiErrors extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);

    private final Map<String, ErrorStyle> styles;

    ApiErrors(Map<String, ErrorStyle> styles) {
        this.styles = styles;
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Object> ours(ApiException e, NativeWebRequest request) {
        return render(new Failure(e.status(), e.code(), e.getMessage(), e, false, Map.of()), new HttpHeaders(), request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> unexpected(Exception e, NativeWebRequest request) {
        log.error("Unhandled error", e);
        return render(new Failure(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", e.getMessage(), e, false, Map.of()),
                new HttpHeaders(), request);
    }

    /** Everything Spring MVC itself rejects lands here (wrong method, unreadable body, unknown route...). */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception e, Object body, HttpHeaders headers,
                                                             HttpStatusCode status, WebRequest request) {
        Map<String, Object> extra = Map.of();
        if (e instanceof MethodArgumentNotValidException invalid) {
            extra = Map.of("errors", invalid.getBindingResult().getFieldErrors().stream()
                    .collect(Collectors.toMap(f -> f.getField(), f -> String.valueOf(f.getDefaultMessage()), (a, b) -> a)));
        }
        return render(new Failure(status, code(e, status), detail(e, status), e, true, extra), headers, request);
    }

    static String code(Exception e, HttpStatusCode status) {
        return switch (e) {
            case NoResourceFoundException ignored -> "NOT_FOUND";
            case HttpRequestMethodNotSupportedException ignored -> "METHOD_NOT_ALLOWED";
            case HttpMessageNotReadableException ignored -> "MALFORMED_BODY";
            case MethodArgumentNotValidException ignored -> "VALIDATION_FAILED";
            case HttpMediaTypeNotSupportedException ignored -> "UNSUPPORTED_MEDIA_TYPE";
            case MissingServletRequestParameterException ignored -> "MISSING_PARAMETER";
            case MissingRequestHeaderException ignored -> "MISSING_HEADER";
            case TypeMismatchException ignored -> "INVALID_PARAMETER";
            case InvalidApiVersionException ignored -> "UNSUPPORTED_API_VERSION";
            case ResponseStatusException r when r.getStatusCode().value() == 403 -> "FORBIDDEN";
            default -> HttpStatus.valueOf(status.value()).name();
        };
    }

    /** Spring's messages can quote our classes; clients get a plain sentence instead. */
    static String detail(Exception e, HttpStatusCode status) {
        return switch (e) {
            case NoResourceFoundException ignored -> "There is nothing at this path";
            case HttpRequestMethodNotSupportedException m -> "This path does not support " + m.getMethod();
            case HttpMessageNotReadableException ignored -> "The request body is not valid JSON of the expected shape";
            case MethodArgumentNotValidException ignored -> "Some fields are invalid; see errors";
            case HttpMediaTypeNotSupportedException m -> "Send application/json, not " + m.getContentType();
            case MissingServletRequestParameterException m -> "Parameter " + m.getParameterName() + " is required";
            case MissingRequestHeaderException m -> "Header " + m.getHeaderName() + " is required";
            case TypeMismatchException m -> "Parameter " + m.getPropertyName() + " has the wrong type";
            case InvalidApiVersionException m -> "API-Version " + m.getVersion() + " is not one this API serves";
            default -> HttpStatus.valueOf(status.value()).getReasonPhrase();
        };
    }

    private ResponseEntity<Object> render(Failure failure, HttpHeaders headers, WebRequest request) {
        var servlet = ((NativeWebRequest) request).getNativeRequest(HttpServletRequest.class);
        return style(servlet, styles).render(failure, headers, servlet);
    }

    static ErrorStyle style(HttpServletRequest request, Map<String, ErrorStyle> styles) {
        var name = request.getParameter(ErrorStyle.PARAMETER);
        return styles.getOrDefault(name == null ? ErrorStyle.DEFAULT : name, styles.get(ErrorStyle.DEFAULT));
    }
}
