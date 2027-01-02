package com.engineeringwithspringboot.showcase.instagram.gateway.web;

import com.engineeringwithspringboot.showcase.instagram.gateway.support.Refused;
import com.engineeringwithspringboot.showcase.instagram.gateway.support.Refused.Code;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.filter.ServerHttpObservationFilter;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Errors are ProblemDetail (RFC 9457), each with a {@code code} and its text (contracts/README.md, "Error codes"), and never
 * with what was sent. Anything unforeseen is a 500 without its internals. This is for what the gateway refuses itself: what a
 * service answered passes through unchanged, and one that didn't answer is {@link UpstreamErrors}'.
 */
@RestControllerAdvice
class ApiErrors extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);

    private final Tracer tracer;

    ApiErrors(Tracer tracer) {
        this.tracer = tracer;
    }

    /** Spring's own refusals: its texts repeat the path or the method. */
    @Override
    protected ResponseEntity<Object> createResponseEntity(Object body, HttpHeaders headers, HttpStatusCode status,
                                                          WebRequest request) {
        return super.createResponseEntity(problem(Code.of(status.value()), status), headers, status, request);
    }

    @ExceptionHandler(Refused.class)
    ResponseEntity<ProblemDetail> refused(Refused e) {
        var problem = problem(e.code(), e.code().status());
        e.properties().forEach(problem::setProperty);
        var answer = ResponseEntity.status(e.code().status());
        if (e.code() == Code.BUSY) {
            answer.header(HttpHeaders.RETRY_AFTER, "1");
        }
        return answer.body(problem);
    }

    /** A query that isn't percent-encoded UTF-8: Tomcat finds out when a route reads it. */
    @ExceptionHandler(InvalidParameterException.class)
    ProblemDetail unreadableQuery() {
        return problem(Code.INVALID_REQUEST, Code.INVALID_REQUEST.status());
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception e, HttpServletRequest request) {
        ServerHttpObservationFilter.findObservationContext(request).ifPresent(context -> context.setError(e));
        var span = tracer.currentSpan();
        if (span != null) {
            span.error(e);
        }
        log.error("unexpected error", e);
        return problem(Code.UNEXPECTED, Code.UNEXPECTED.status());
    }

    private static ProblemDetail problem(Code code, HttpStatusCode status) {
        var problem = ProblemDetail.forStatusAndDetail(status, code.text());
        problem.setProperty("code", code.key());
        return problem;
    }
}
