package com.engineeringwithspringboot.showcase.uber.gateway.web;

import com.engineeringwithspringboot.showcase.uber.gateway.ExchangeDeadline;
import com.engineeringwithspringboot.showcase.uber.gateway.support.Refused.Code;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import org.apache.catalina.connector.ClientAbortException;
import org.apache.hc.client5.http.ConnectTimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.server.mvc.common.MvcUtils;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * When the service behind a route doesn't answer, the gateway says so as a ProblemDetail naming the service: 504
 * {@code upstream-timeout} when it was too slow, 502 {@code upstream-unavailable} when it couldn't be reached, broke off or
 * answered something that can't be read. Without this it would be a bare 500, as if the gateway itself were broken. Once
 * part of the answer has gone out it is too late for that: the connection is closed, so that half an answer can't be taken
 * for a whole one. A push stream has no whole: it just ends, and the phone opens it again.
 */
@Component
public class UpstreamErrors implements HandlerExceptionResolver, Ordered {

    private static final Logger log = LoggerFactory.getLogger(UpstreamErrors.class);

    private static final String ASKED = UpstreamErrors.class.getName() + ".asked";

    private final Outages outages;

    UpstreamErrors(Outages outages) {
        this.outages = outages;
    }

    /** The request is about to go out: whatever goes wrong from here on is the service's doing. */
    public static void asking(HttpServletRequest request) {
        request.setAttribute(ASKED, true);
    }

    @Override
    public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response, Object handler,
                                         Exception ex) {
        if (SlowPhones.tooSlow(ex)) {
            return tooSlow(response, ex);
        }
        if (causedBy(ex, ClientAbortException.class)) {
            return new ModelAndView();   // gone, or silent for too long: Tomcat has set the answer, 400 or 408
        }
        var routeId = request.getAttribute(MvcUtils.GATEWAY_ROUTE_ID_ATTR);
        if (routeId == null || request.getAttribute(ASKED) == null) {
            return null;
        }
        var service = service(routeId);
        if (response.isCommitted() && SlowPhones.streams(request)) {
            if (!ExchangeDeadline.gaveUp(request)) {
                outages.failed(service, "%s broke off (%s)".formatted(routeId, rootCause(ex)));
            }
            return new ModelAndView();
        }
        if (response.isCommitted()) {
            log.warn("{} broke off its answer ({})", routeId, rootCause(ex));
            throw new IllegalStateException(service + " broke off its answer", ex);   // Tomcat closes the connection
        }
        var code = timedOut(ex) ? Code.UPSTREAM_TIMEOUT : Code.UPSTREAM_UNAVAILABLE;
        outages.failed(service, "%s -> %d (%s)".formatted(routeId, code.status().value(), rootCause(ex)));
        try {
            Problems.write(response, code, service);
        } catch (IOException e) {
            return null;
        }
        return new ModelAndView();
    }

    /** Not the service's fault, and not a refusal either: 408 is for trying again. */
    private static ModelAndView tooSlow(HttpServletResponse response, Exception ex) {
        if (response.isCommitted()) {
            throw new IllegalStateException("half an answer", ex);          // SlowPhones has the connection closed
        }
        try {
            response.sendError(HttpServletResponse.SC_REQUEST_TIMEOUT);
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

    /** The deadline passed. A connect that timed out is a SocketTimeoutException too, but it means unreachable. */
    private static boolean timedOut(Throwable ex) {
        for (var cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConnectTimeoutException || cause instanceof ConnectException) {
                return false;
            }
            if (cause instanceof SocketTimeoutException) {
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
