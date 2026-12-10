package com.engineeringwithspringboot.apigateway.backend;

import java.util.List;
import java.util.Map;

/** One request as a backend saw it, after the gateway. Header names are lower-case. */
public record Received(String method, String path, String query, Map<String, List<String>> headers, String body) {

    public List<String> header(String name) {
        return headers.getOrDefault(name.toLowerCase(), List.of());
    }
}
