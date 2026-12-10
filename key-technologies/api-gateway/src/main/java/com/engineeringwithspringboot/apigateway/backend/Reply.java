package com.engineeringwithspringboot.apigateway.backend;

import java.util.Map;

/** What a stand-in backend answers. */
public record Reply(int status, Map<String, String> headers, String body) {

    public static Reply json(int status, String body) {
        return new Reply(status, Map.of("Content-Type", "application/json"), body);
    }
}
