package com.engineeringwithspringboot.showcase.topk.gateway.web;

import com.engineeringwithspringboot.showcase.topk.gateway.support.Refused.Code;
import com.engineeringwithspringboot.showcase.topk.gateway.support.Route;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
    public void invoke(Request request, Response response) throws IOException, ServletException {
        super.invoke(request, response);
        if (SlowCallers.gaveUpOn(request)) {
            request.getCoyoteRequest().action(ActionCode.DISABLE_SWALLOW_INPUT, null);      // else Tomcat waits for the rest
        }
    }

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
        if (status == 400 && headersTooLarge(request, throwable)) {
            status = HttpStatus.REQUEST_HEADER_FIELDS_TOO_LARGE.value();
            response.setStatus(status);
        }
        try {
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            var writer = response.getReporter();
            if (writer != null) {
                writer.write(Problems.json(status, code(status, request), null));
                response.finishResponse();
            }
        } catch (IOException | IllegalStateException e) {
            // the client has gone; nothing to report to
        }
    }

    /** 408: the caller was too slow with the body. A desk has to know that it may send its loans again. */
    private static Code code(int status, Request request) {
        return status == 408 && Route.LOANS.equals(request.getRequestURI()) ? Code.NOT_RECORDED : Code.of(status);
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
