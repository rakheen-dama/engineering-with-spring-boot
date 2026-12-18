package com.engineeringwithspringboot.showcase.scalingreads.app.web;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.scalingreads.app.Instance;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Talks to one instance as a browser or a load balancer would. */
final class Http {

    record Answer(int status, HttpResponse<String> http, JsonNode json, Duration took) {

        String text(String pointer) {
            return json.at(pointer).asString();
        }
    }

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    final int port;
    final int managementPort;

    Http(Instance app) {
        this.port = Integer.parseInt(app.context.getEnvironment().getRequiredProperty("local.server.port"));
        this.managementPort = Integer.parseInt(app.context.getEnvironment().getRequiredProperty("local.management.port"));
    }

    Answer get(String path) throws Exception {
        return send(port, path, "GET", null);
    }

    Answer put(String path, String body) throws Exception {
        return send(port, path, "PUT", body);
    }

    Answer post(String path, String body) throws Exception {
        return send(port, path, "POST", body);
    }

    int probe(String group) throws Exception {
        return send(managementPort, "/actuator/health/" + group, "GET", null).status();
    }

    /** Exactly this request line: Java's client would tidy the path up. */
    String raw(String path) throws IOException {
        try (var socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n").getBytes(UTF_8));
            return new String(socket.getInputStream().readAllBytes(), UTF_8);
        }
    }

    private static Answer send(int port, String path, String method, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .header("Content-Type", "application/json").build();
        long asked = System.nanoTime();
        var http = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        return new Answer(http.statusCode(), http, http.body().isEmpty() ? null : JsonMapper.shared().readTree(http.body()),
                Duration.ofNanos(System.nanoTime() - asked));
    }
}
