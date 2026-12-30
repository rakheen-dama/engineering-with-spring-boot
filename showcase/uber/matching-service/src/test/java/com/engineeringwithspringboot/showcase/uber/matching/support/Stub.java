package com.engineeringwithspringboot.showcase.uber.matching.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Another service, as contracts/openapi/internal-api.yaml says it. Without this service's token it answers 401. */
public abstract class Stub implements AutoCloseable {

    static final JsonMapper JSON = JsonMapper.builder().build();

    public record Call(String method, String path, String query, JsonNode body, String traceparent, Instant at) {
    }

    record Reply(int status, Object body) {

        static Reply problem(int status, String code) {
            return new Reply(status, JSON.createObjectNode().put("status", status).put("code", code).put("detail", "test"));
        }
    }

    private final String token;
    private final HttpServer server;
    private final List<Call> calls = new CopyOnWriteArrayList<>();

    Stub(String token) {
        this.token = token;
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 1024);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
    }

    abstract Reply answer(Call call) throws Exception;

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            var sent = exchange.getRequestBody().readAllBytes();
            var uri = exchange.getRequestURI();
            var call = new Call(exchange.getRequestMethod(), uri.getPath(), uri.getQuery() == null ? "" : uri.getQuery(),
                    sent.length == 0 ? null : JSON.readTree(sent), exchange.getRequestHeaders().getFirst("traceparent"),
                    Instant.now());
            Reply reply;
            if (!token.equals(exchange.getRequestHeaders().getFirst("X-Caller-Token"))) {
                reply = Reply.problem(401, "caller-unknown");
            } else {
                calls.add(call);
                reply = answer(call);
            }
            var body = reply.body() == null ? new byte[0] : JSON.writeValueAsString(reply.body()).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", reply.status() < 400 ? "application/json" : "application/problem+json");
            exchange.sendResponseHeaders(reply.status(), body.length == 0 ? -1 : body.length);
            exchange.getResponseBody().write(body);
        } catch (IOException e) {
            throw e;                                             // the caller has hung up
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public List<Call> calls() {
        return calls;
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
