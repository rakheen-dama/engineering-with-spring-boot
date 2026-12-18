package com.engineeringwithspringboot.showcase.digitalwallet.gateway.web;

import com.engineeringwithspringboot.showcase.digitalwallet.gateway.support.Refused;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/** ProblemDetail (RFC 9457) from a filter, where no controller advice answers. The texts are ours: nothing to escape. */
public final class Problems {

    private Problems() {
    }

    public static void write(HttpServletResponse response, Refused refusal) throws IOException {
        write(response, refusal.code().status(), refusal.code().title(), refusal.code().key(), refusal.getMessage());
    }

    public static void write(HttpServletResponse response, HttpStatus status, String code, String detail)
            throws IOException {
        write(response, status, status.getReasonPhrase(), code, detail);
    }

    private static void write(HttpServletResponse response, HttpStatus status, String title, String code, String detail)
            throws IOException {
        writeJson(response, status.value(), "{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":"
                + status.value() + ",\"detail\":\"" + detail + "\",\"code\":\"" + code + "\"}");
    }

    /** Replaces whatever was about to be sent, an upstream's length included. */
    static void writeJson(HttpServletResponse response, int status, String problem) throws IOException {
        var body = problem.getBytes(StandardCharsets.UTF_8);
        response.resetBuffer();
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
    }
}
