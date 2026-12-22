package com.engineeringwithspringboot.showcase.strava.activity.web;

import com.engineeringwithspringboot.showcase.strava.activity.support.Refused.Code;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/** Errors answered before Spring MVC is reached. */
final class Answers {

    static final String RETRY_AFTER = "1";

    private Answers() {
    }

    static void write(HttpServletResponse response, Code code) throws IOException {
        response.setStatus(code.status().value());
        if (code.status() == HttpStatus.SERVICE_UNAVAILABLE) {
            response.setHeader(HttpHeaders.RETRY_AFTER, RETRY_AFTER);
        }
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(json(code));
    }

    /** None of the texts has anything in it that JSON would want escaped. */
    static String json(Code code) {
        return "{\"type\":\"about:blank\",\"title\":\"%s\",\"status\":%d,\"detail\":\"%s\",\"code\":\"%s\"}".formatted(
                code.status().getReasonPhrase(), code.status().value(), code.text(), code.key());
    }
}
