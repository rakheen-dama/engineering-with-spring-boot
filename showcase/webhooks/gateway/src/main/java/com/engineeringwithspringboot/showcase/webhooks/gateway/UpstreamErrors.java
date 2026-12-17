package com.engineeringwithspringboot.showcase.webhooks.gateway;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;
import tools.jackson.databind.json.JsonMapper;

/**
 * When the service behind a route doesn't answer, the gateway says so as a ProblemDetail naming the service: 504
 * when it was too slow ({@code spring.http.clients.read-timeout}), 502 when it couldn't be reached (refused, or no
 * connection within the connect timeout). Without this the proxy's {@link ResourceAccessException} is a bare 500,
 * as if the gateway itself were broken.
 */
@Component
class UpstreamErrors implements HandlerExceptionResolver, Ordered {

    private static final Logger log = LoggerFactory.getLogger(UpstreamErrors.class);

    private static final Pattern SERVICE = Pattern.compile(
            "^/api/(?:accounts/[^/]+/(orders|endpoints|deliveries|endpoint-health)|(demo-merchant)|docs/([a-z-]+))");

    private final JsonMapper json;

    UpstreamErrors(JsonMapper json) {
        this.json = json;
    }

    @Override
    public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response, Object handler,
                                         Exception ex) {
        if (BodyLimit.exceeded(ex)) {
            return write(response, BodyLimit.problem());
        }
        if (!upstreamFailure(ex)) {
            return null;
        }
        var service = service(request.getRequestURI());
        var timedOut = timedOut(ex);
        var problem = ProblemDetail.forStatusAndDetail(
                timedOut ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.BAD_GATEWAY,
                service + (timedOut ? " did not answer in time" : " unavailable"));
        problem.setTitle(timedOut ? "Gateway Timeout" : "Bad Gateway");
        problem.setProperty("service", service);
        log.warn("{} {} -> {}: {} ({})", request.getMethod(), request.getRequestURI(), problem.getStatus(),
                problem.getDetail(), rootCause(ex));
        return write(response, problem);
    }

    private ModelAndView write(HttpServletResponse response, ProblemDetail problem) {
        try {
            response.setStatus(problem.getStatus());
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(json.writeValueAsString(problem));
        } catch (IOException e) {
            return null;
        }
        return new ModelAndView();
    }

    private static String rootCause(Throwable ex) {
        var cause = ex;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getClass().getSimpleName() + (cause.getMessage() == null ? "" : ": " + cause.getMessage());
    }

    static String service(String path) {
        var m = SERVICE.matcher(path);
        if (!m.find()) {
            return "upstream service";
        }
        if (m.group(1) != null) {
            return switch (m.group(1)) {
                case "orders" -> "orders-service";
                case "endpoints" -> "subscription-service";
                default -> "delivery-service";
            };
        }
        return m.group(2) != null ? "merchant-app" : m.group(3);
    }

    private static boolean upstreamFailure(Throwable ex) {
        for (var cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof ResourceAccessException) {
                return true;
            }
        }
        return false;
    }

    /** A read timeout. A connect that timed out is a ConnectException (the JDK client wraps it): unreachable. */
    private static boolean timedOut(Throwable ex) {
        for (var cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpConnectTimeoutException || cause instanceof ConnectException) {
                return false;
            }
            if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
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
