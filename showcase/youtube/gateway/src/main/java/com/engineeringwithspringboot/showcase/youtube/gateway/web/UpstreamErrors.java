package com.engineeringwithspringboot.showcase.youtube.gateway.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import org.apache.catalina.connector.ClientAbortException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.server.mvc.common.MvcUtils;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;
import tools.jackson.databind.json.JsonMapper;

/**
 * When the service behind a route doesn't answer, the gateway says so as a ProblemDetail naming the service: 504
 * {@code upstream-timeout} when it was too slow, 502 {@code upstream-unavailable} when it couldn't be reached, broke off or
 * answered something that can't be read. Without this it would be a bare 500, as if the gateway itself were broken. Once
 * part of the answer has gone out it is too late for that: the connection is closed, so that half an answer can't be taken
 * for a whole one.
 */
@Component
public class UpstreamErrors implements HandlerExceptionResolver, Ordered {

    private static final Logger log = LoggerFactory.getLogger(UpstreamErrors.class);

    private static final String ASKED = UpstreamErrors.class.getName() + ".asked";

    private final JsonMapper json;
    private final Outages outages;

    UpstreamErrors(JsonMapper json, Outages outages) {
        this.json = json;
        this.outages = outages;
    }

    /** The request is about to go out: whatever goes wrong from here on is the service's doing. */
    public static void asking(HttpServletRequest request) {
        request.setAttribute(ASKED, true);
    }

    @Override
    public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response, Object handler,
                                         Exception ex) {
        var routeId = request.getAttribute(MvcUtils.GATEWAY_ROUTE_ID_ATTR);
        if (routeId == null || request.getAttribute(ASKED) == null) {
            return null;
        }
        if (causedBy(ex, ClientAbortException.class)) {
            return new ModelAndView();   // the client has gone
        }
        var service = service(routeId);
        if (response.isCommitted()) {
            log.warn("{} {}: {} broke off its answer ({})", request.getMethod(), request.getRequestURI(), service,
                    rootCause(ex));
            throw new IllegalStateException(service + " broke off its answer", ex);   // Tomcat closes the connection
        }
        var timedOut = timedOut(ex);
        var problem = ProblemDetail.forStatusAndDetail(
                timedOut ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.BAD_GATEWAY,
                service + (timedOut ? " did not answer in time" : " unavailable"));
        problem.setProperty("code", timedOut ? "upstream-timeout" : "upstream-unavailable");
        problem.setProperty("service", service);
        outages.failed(service, "%s %s -> %d (%s)".formatted(request.getMethod(), request.getRequestURI(), problem.getStatus(),
                rootCause(ex)));
        return write(response, problem);
    }

    private ModelAndView write(HttpServletResponse response, ProblemDetail problem) {
        try {
            Problems.writeJson(response, problem.getStatus(), json.writeValueAsString(problem));
        } catch (IOException e) {
            return null;
        }
        return new ModelAndView();
    }

    /** A route's id is {@code <service>:<what>}. */
    private static String service(Object routeId) {
        return routeId.toString().split(":", 2)[0];
    }

    private static String rootCause(Throwable ex) {
        var cause = ex;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getClass().getSimpleName() + (cause.getMessage() == null ? "" : ": " + cause.getMessage());
    }

    private static boolean causedBy(Throwable ex, Class<? extends Throwable> type) {
        for (var cause = ex; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The deadline passed. A connect that timed out is a ConnectException (the JDK client wraps it): unreachable. Inside
     * the body, the client ends the call itself, and the only trace of why is the message.
     */
    private static boolean timedOut(Throwable ex) {
        for (var cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpConnectTimeoutException || cause instanceof ConnectException) {
                return false;
            }
            if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException
                    || cause instanceof IOException && "subscription cancelled".equals(cause.getMessage())) {
                return true;
            }
        }
        return false;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
