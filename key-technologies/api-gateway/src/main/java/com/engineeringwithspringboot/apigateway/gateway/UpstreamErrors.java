package com.engineeringwithspringboot.apigateway.gateway;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * When the gateway cannot get an answer from a backend, it says so: 504 Gateway Timeout when the backend
 * was too slow ({@code spring.http.clients.read-timeout}), 502 Bad Gateway when it could not be reached.
 * Without this, the proxy client's {@link ResourceAccessException} becomes a 500, as if the gateway itself
 * were broken.
 */
@Component
class UpstreamErrors implements HandlerExceptionResolver, Ordered {

    @Override
    public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response, Object handler,
                                         Exception ex) {
        if (!upstreamFailure(ex)) return null;
        var status = timedOut(ex) ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.BAD_GATEWAY;
        try {
            response.sendError(status.value(), ex.getMessage());
        } catch (IOException e) {
            return null;
        }
        return new ModelAndView();
    }

    /** The proxy client's failure, possibly wrapped (the retry filter rethrows it in a RetryException). */
    private static boolean upstreamFailure(Throwable ex) {
        for (var cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof ResourceAccessException) return true;
        }
        return false;
    }

    private static boolean timedOut(Throwable ex) {
        for (var cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpConnectTimeoutException || cause instanceof ConnectException) return false;
            if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) return true;
        }
        return false;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
