package com.engineeringwithspringboot.showcase.topk.loaningest.web;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused.Code;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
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
        problem.setType(URI.create("about:blank"));                  // said, as in contracts/examples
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
        if (code == Code.PASS_INVALID) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(json(code));
    }
}
