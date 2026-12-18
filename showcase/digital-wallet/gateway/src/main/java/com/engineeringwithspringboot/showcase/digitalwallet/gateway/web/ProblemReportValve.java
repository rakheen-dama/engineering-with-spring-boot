package com.engineeringwithspringboot.showcase.digitalwallet.gateway.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.catalina.Valve;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.core.StandardHost;
import org.apache.catalina.valves.ErrorReportValve;
import org.apache.coyote.ActionCode;
import org.apache.tomcat.util.res.StringManager;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

/**
 * Tomcat refuses some requests before Spring sees them: an encoded slash ({@code %2F}) in the path, an invalid URI,
 * request headers over {@code server.max-http-request-header-size}. Its error report valve then answers with an HTML
 * page. This valve answers them as ProblemDetail instead, like every other error from the API: oversized headers as
 * 431, the rest as 400. (No {@code X-Trace-Id}: the request never reached the code that starts a trace.)
 */
public class ProblemReportValve extends ErrorReportValve {

    /** The message Tomcat's HTTP/1.1 parser gives when the request headers don't fit (same locale as Tomcat's). */
    private static final String HEADERS_TOO_LARGE =
            StringManager.getManager("org.apache.coyote.http11").getString("iib.requestheadertoolarge.error");

    @Override
    protected void report(Request request, Response response, Throwable throwable) {
        int status = response.getStatus();
        if (status < 400 || response.getContentWritten() > 0 || !response.setErrorReported()) {
            return;
        }
        var io = new AtomicBoolean(false);
        response.getCoyoteResponse().action(ActionCode.IS_IO_ALLOWED, io);
        if (!io.get()) {
            return;
        }
        String detail;
        if (status == 400 && headersTooLarge(request, throwable)) {
            status = HttpStatus.REQUEST_HEADER_FIELDS_TOO_LARGE.value();
            response.setStatus(status);
            detail = "the request headers are larger than the server accepts";
        } else if (status == 400) {
            detail = "the request could not be parsed (for example, an encoded slash in the path)";
        } else {
            detail = null;
        }
        var reason = HttpStatus.resolve(status);
        var title = reason == null ? "Error" : reason.getReasonPhrase();
        if (detail == null) {
            detail = title.toLowerCase(Locale.ROOT);
        }
        try {
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            var writer = response.getReporter();
            if (writer != null) {
                writer.write("{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":" + status
                        + ",\"detail\":\"" + detail + "\",\"code\":\"" + code(status) + "\"}");
                response.finishResponse();
            }
        } catch (IOException | IllegalStateException e) {
            // the client has gone; nothing to report to
        }
    }

    private static String code(int status) {
        return switch (status) {
            case 404 -> "not-found";
            case 405 -> "method-not-allowed";
            case 431 -> "headers-too-large";
            default -> status < 500 ? "invalid-request" : "unexpected";
        };
    }

    /** Tomcat's parser keeps the exception it failed with on the request (see {@code AbstractProcessor}). */
    private static boolean headersTooLarge(Request request, Throwable throwable) {
        var failure = throwable != null ? throwable
                : request.getCoyoteRequest().getAttribute(jakarta.servlet.RequestDispatcher.ERROR_EXCEPTION);
        return failure instanceof IllegalArgumentException e && HEADERS_TOO_LARGE.equals(e.getMessage());
    }

    /**
     * Replaces the host's error report valve (Spring Boot adds one that hides server details) with this one. Runs
     * last, so it sees Boot's valve.
     */
    @Component
    static class Install implements WebServerFactoryCustomizer<TomcatServletWebServerFactory>, Ordered {

        @Override
        public void customize(TomcatServletWebServerFactory factory) {
            factory.addContextCustomizers(context -> {
                if (context.getParent() instanceof StandardHost host) {
                    for (Valve valve : host.getPipeline().getValves()) {
                        if (valve instanceof ErrorReportValve && !(valve instanceof ProblemReportValve)) {
                            host.getPipeline().removeValve(valve);
                        }
                    }
                    host.setErrorReportValveClass(ProblemReportValve.class.getName());
                    host.getPipeline().addValve(new ProblemReportValve());
                }
            });
        }

        @Override
        public int getOrder() {
            return Ordered.LOWEST_PRECEDENCE;
        }
    }
}
