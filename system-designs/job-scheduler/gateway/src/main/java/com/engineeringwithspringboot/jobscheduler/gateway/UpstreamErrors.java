package com.engineeringwithspringboot.jobscheduler.gateway;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import org.apache.hc.client5.http.ConnectTimeoutException;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * When the gateway gets no answer from the service behind it, it says which failure it was: 504 Gateway Timeout when
 * the service was too slow ({@code spring.http.clients.read-timeout}), 502 Bad Gateway when it couldn't be reached
 * (refused, or no connection within the connect timeout). Without this the proxy client's
 * {@link ResourceAccessException} is a 500, as if the gateway itself were broken. As in key-technologies/api-gateway.
 */
@Component
class UpstreamErrors implements HandlerExceptionResolver, Ordered {

    @Override
    public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response, Object handler,
                                         Exception ex) {
        if (!upstreamFailure(ex)) {
            return null;
        }
        var status = timedOut(ex) ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.BAD_GATEWAY;
        try {
            response.sendError(status.value(), ex.getMessage());
        } catch (IOException e) {
            return null;
        }
        return new ModelAndView();
    }

    private static boolean upstreamFailure(Throwable ex) {
        for (var cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof ResourceAccessException) {
                return true;
            }
        }
        return false;
    }

    /** A read timeout. A connect that timed out is a SocketTimeoutException too, but it means unreachable. */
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
