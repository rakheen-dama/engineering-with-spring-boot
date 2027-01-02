package com.engineeringwithspringboot.showcase.instagram.processing.web;

import com.engineeringwithspringboot.showcase.instagram.processing.support.Refused.Code;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;

/** A code as a ProblemDetail (RFC 9457). The texts are ours: nothing to escape. */
final class Problems {

    private Problems() {
    }

    static ProblemDetail of(Code code) {
        var problem = ProblemDetail.forStatusAndDetail(code.status(), code.text());
        problem.setTitle(code.status().getReasonPhrase());
        problem.setProperty("code", code.key());
        return problem;
    }

    static String json(Code code) {
        return "{\"type\":\"about:blank\",\"title\":\"" + code.status().getReasonPhrase() + "\",\"status\":"
                + code.status().value() + ",\"detail\":\"" + code.text() + "\",\"code\":\"" + code.key() + "\"}";
    }

    /** From a filter, where no controller advice answers. */
    static void write(HttpServletResponse response, Code code) throws IOException {
        response.setStatus(code.status().value());
        if (code.retryAfter() > 0) {
            response.setHeader(HttpHeaders.RETRY_AFTER, Integer.toString(code.retryAfter()));
        }
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(json(code));
    }
}
