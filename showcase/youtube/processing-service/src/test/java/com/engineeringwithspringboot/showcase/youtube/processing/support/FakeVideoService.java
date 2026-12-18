package com.engineeringwithspringboot.showcase.youtube.processing.support;

import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * video-service's side of contracts/openapi/internal-api.yaml: the statuses a clip may go through, and the answers. What is
 * published is held against its schema. While {@link #away}, it answers 503 to everything.
 */
public final class FakeVideoService {

    private static final Pattern PATH = Pattern.compile("/internal/clips/([0-9a-f-]{36})/(start|published|refused)");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public static final class Clip {

        public volatile String status = "uploaded";
        public volatile JsonNode report;                 // what was published, or why it was refused
        public final List<String> calls = new CopyOnWriteArrayList<>();
        public final Set<String> runs = ConcurrentHashMap.newKeySet();
    }

    public final Map<String, Clip> clips = new ConcurrentHashMap<>();
    public final List<UUID> waiting = new CopyOnWriteArrayList<>();
    /** Requests without the token: in J8, what a playlist made somebody ask for. */
    public final List<String> strangers = new CopyOnWriteArrayList<>();
    public volatile boolean away;
    public volatile int refusedWhileAway;

    private final HttpServer server;
    private final String token;

    public FakeVideoService(String token) {
        this.token = token;
        try {
            this.server = HttpServer.create(new InetSocketAddress("0.0.0.0", 0), 0);      // containers ask too
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::answer);
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public Clip upload(UUID id) {
        var clip = new Clip();
        clips.put(id.toString(), clip);
        return clip;
    }

    private void answer(HttpExchange exchange) throws IOException {
        try (exchange) {
            var path = exchange.getRequestURI().getPath();
            if (!token.equals(exchange.getRequestHeaders().getFirst("X-Caller-Token"))) {
                strangers.add(path);
                send(exchange, 401, "{\"code\":\"caller-unknown\"}");
                return;
            }
            if (away) {
                refusedWhileAway++;
                send(exchange, 503, "{\"code\":\"database-unavailable\"}");
                return;
            }
            var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (path.equals("/internal/clips/waiting")) {
                var query = exchange.getRequestURI().getQuery();          // two at a time; "next" is whatever we like
                int from = query == null ? 0 : Integer.parseInt(query.replace("after=", "").replace("+ & next ", ""));
                var items = waiting.stream().skip(from).limit(2).map(id -> Map.of("clipId", id.toString(), "uploadedAt", "2026-12-18T10:00:00Z")).toList();
                send(exchange, 200, JSON.writeValueAsString(Map.of("items", items))
                        .replaceFirst("}$", ",\"next\":" + (waiting.size() > from + 2 ? "\"+ & next " + (from + 2) + "\"" : "null") + "}"));
                return;
            }
            var call = PATH.matcher(path);
            if (!call.matches()) {
                send(exchange, 404, "{\"code\":\"not-found\"}");
                return;
            }
            var clip = clips.get(call.group(1));
            if (clip != null) {
                clip.calls.add(call.group(2));
            }
            var answer = switch (call.group(2)) {
                case "start" -> start(clip, body);
                case "published" -> published(clip, body);
                default -> refused(clip, body);
            };
            send(exchange, answer.status(), answer.body());
        }
    }

    private record Answer(int status, String body) {
    }

    private static Answer start(Clip clip, String body) {
        var run = body.isEmpty() ? "" : JSON.readTree(body).path("run").asString("");
        if (run.isEmpty() || run.length() > 100) {
            return new Answer(400, "{\"code\":\"invalid-request\"}");
        }
        return new Answer(200, clip == null ? "{\"start\":false,\"reason\":\"unknown-clip\"}" : yesOrNo(clip, run));
    }

    private static String yesOrNo(Clip clip, String run) {
        return switch (clip.status) {
            case "finishing", "uploaded", "processing" -> {
                clip.status = "processing";
                clip.runs.add(run);
                yield "{\"start\":true,\"owner\":\"tomas\",\"sizeBytes\":1,\"uploadedAt\":\"2026-12-18T10:00:00Z\",\"more\":1,\"runs\":"
                        + clip.runs.size() + "}";
            }
            case "ready" -> "{\"start\":false,\"reason\":\"already-published\"}";
            case "refused" -> "{\"start\":false,\"reason\":\"already-refused\"}";
            default -> "{\"start\":false,\"reason\":\"not-uploaded\"}";
        };
    }

    private static Answer published(Clip clip, String body) throws IOException {
        if (clip == null) {
            return new Answer(404, "{\"code\":\"not-found\"}");
        }
        var problems = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(Files.readString(Path.of("../contracts/schemas/published.schema.json")), InputFormat.JSON)
                .validate(body, InputFormat.JSON);
        if (!problems.isEmpty()) {
            return new Answer(400, "{\"code\":\"invalid-request\",\"detail\":\"" + problems.getFirst() + "\"}");
        }
        if (clip.status.equals("processing")) {
            clip.report = JSON.readTree(body);
            clip.status = "ready";
        }
        return clip.status.equals("ready") ? new Answer(204, "") : new Answer(409, "{\"code\":\"clip-not-processing\"}");
    }

    private static Answer refused(Clip clip, String body) {
        if (clip == null) {
            return new Answer(404, "{\"code\":\"not-found\"}");
        }
        if (clip.status.equals("processing")) {
            clip.report = JSON.readTree(body);
            clip.status = "refused";
        }
        return clip.status.equals("refused") ? new Answer(204, "") : new Answer(409, "{\"code\":\"clip-ready\"}");
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        var bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", status < 400 ? "application/json" : "application/problem+json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            exchange.getResponseBody().write(bytes);
        }
    }
}
