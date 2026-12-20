package com.engineeringwithspringboot.showcase.strava.companions.web;

import com.engineeringwithspringboot.showcase.strava.companions.support.Refused.Code;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/** ProblemDetail (RFC 9457) from where no controller advice answers. The texts are ours: nothing to escape. */
final class Problems {

    private Problems() {
    }

    static String json(int status, Code code) {
        var reason = HttpStatus.resolve(status);
        return "{\"type\":\"about:blank\",\"title\":\"" + (reason == null ? "Error" : reason.getReasonPhrase())
                + "\",\"status\":" + status + ",\"detail\":\"" + code.text() + "\",\"code\":\"" + code.key() + "\"}";
    }

    static void write(HttpServletResponse response, Code code) throws IOException {
        var body = json(code.status().value(), code).getBytes(StandardCharsets.UTF_8);
        response.resetBuffer();
        response.setStatus(code.status().value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
    }
}
