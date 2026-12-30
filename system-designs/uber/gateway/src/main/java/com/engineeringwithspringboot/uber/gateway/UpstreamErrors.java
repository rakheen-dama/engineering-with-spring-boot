package com.engineeringwithspringboot.uber.gateway;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * No answer from the service behind the gateway: 504 Gateway Timeout when it was too slow, 502 Bad Gateway when it
 * couldn't be reached. Without this the proxy client's {@link ResourceAccessException} is a 500, as if the gateway
 * itself were broken. As in key-technologies/api-gateway.
 */
@Component
class UpstreamErrors implements HandlerExceptionResolver, Ordered {

    @Override
    public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response, Object handler,
                                         Exception ex) {
        if (!has(ex, ResourceAccessException.class)) {
            return null;
        }
        boolean tooSlow = has(ex, HttpTimeoutException.class) && !has(ex, HttpConnectTimeoutException.class);
        try {
            response.sendError((tooSlow ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.BAD_GATEWAY).value());
        } catch (IOException e) {
            return null;
        }
        return new ModelAndView();
    }

    private static boolean has(Throwable ex, Class<? extends Throwable> type) {
        for (var cause = ex; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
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
