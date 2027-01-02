package com.engineeringwithspringboot.showcase.instagram.gateway.web;

import com.engineeringwithspringboot.showcase.instagram.gateway.support.Refused.Code;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/** ProblemDetail (RFC 9457) from where no controller advice answers. The texts are ours: nothing to escape. */
final class Problems {

    private Problems() {
    }

    static String json(int status, Code code, String service) {
        var reason = HttpStatus.resolve(status);
        return "{\"type\":\"about:blank\",\"title\":\"" + (reason == null ? "Error" : reason.getReasonPhrase())
                + "\",\"status\":" + status + ",\"detail\":\"" + code.text() + "\",\"code\":\"" + code.key() + "\""
                + (service == null ? "" : ",\"service\":\"" + service + "\"") + "}";
    }

    static void write(HttpServletResponse response, Code code) throws IOException {
        write(response, code, null);
    }

    /** Replaces whatever was about to be sent, an upstream's length included. */
    static void write(HttpServletResponse response, Code code, String service) throws IOException {
        var body = json(code.status().value(), code, service).getBytes(StandardCharsets.UTF_8);
        response.resetBuffer();
        response.setStatus(code.status().value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
    }
}
