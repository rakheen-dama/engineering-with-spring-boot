package com.engineeringwithspringboot.showcase.topk.gateway.web;

import com.engineeringwithspringboot.showcase.topk.gateway.support.Refused.Code;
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

    /** A 400 that says which field is wrong, and what was expected. */
    static void invalid(HttpServletResponse response, String field, String message) throws IOException {
        var problem = json(Code.INVALID_REQUEST.status().value(), Code.INVALID_REQUEST, null);
        send(response, Code.INVALID_REQUEST, problem.substring(0, problem.length() - 1)
                + ",\"errors\":[{\"field\":\"" + field + "\",\"message\":\"" + message + "\"}]}");
    }

    /** Replaces whatever was about to be sent, an upstream's length included. */
    static void write(HttpServletResponse response, Code code, String service) throws IOException {
        send(response, code, json(code.status().value(), code, service));
    }

    private static void send(HttpServletResponse response, Code code, String problem) throws IOException {
        var body = problem.getBytes(StandardCharsets.UTF_8);
        response.resetBuffer();
        response.setStatus(code.status().value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
    }
}
