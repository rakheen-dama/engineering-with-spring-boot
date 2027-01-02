package com.engineeringwithspringboot.showcase.instagram.processing.support;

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
 * post-service's side of contracts/openapi/internal-api.yaml and contracts/drafts.md: the statuses a draft may go through, and the
 * answers. What is reported ready is held against its schema. While {@link #away}, it answers 503 to everything.
 */
public final class FakePostService {

    private static final Pattern PATH = Pattern.compile("/internal/drafts/([0-9a-f-]{36})/(start|ready|refused)");
    private static final Set<String> MAY_START = Set.of("finishing", "uploaded", "processing");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public static final class Draft {

        public final String kind;
        public volatile String status = "uploaded";
        public volatile String postId;
        public volatile JsonNode report;                 // what is ready, or why it was refused
        public final List<String> calls = new CopyOnWriteArrayList<>();
        public final Set<String> runs = ConcurrentHashMap.newKeySet();
        /** So many answers to this call get lost on their way: what was asked for has happened. */
        public volatile int losesAnswersToReady;
        /** What somebody else makes of the draft right before this call is heard, by the call's name. */
        public final Map<String, String> becomes = new ConcurrentHashMap<>();

        Draft(String kind) {
            this.kind = kind;
        }
    }

    private record Answer(int status, String body) {
    }

    public final Map<String, Draft> drafts = new ConcurrentHashMap<>();
    public final List<UUID> waiting = new CopyOnWriteArrayList<>();
    /** Requests without the token: what a playlist made somebody ask for. */
    public final List<String> strangers = new CopyOnWriteArrayList<>();
    public volatile boolean away;

    private final HttpServer server;
    private final String token;

    public FakePostService(String token) {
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

    public Draft upload(UUID id, String kind) {
        var draft = new Draft(kind);
        drafts.put(id.toString(), draft);
        return draft;
    }

    private void answer(HttpExchange exchange) throws IOException {
        try (exchange) {
            var path = exchange.getRequestURI().getPath();
            if (!token.equals(exchange.getRequestHeaders().getFirst("X-Caller-Token"))) {
                strangers.add(path);
                send(exchange, problem(401, "caller-unknown", null));
                return;
            }
            if (away) {
                send(exchange, problem(503, "database-unavailable", null));
                return;
            }
            var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (path.equals("/internal/drafts/waiting")) {
                send(exchange, waiting(exchange.getRequestURI().getQuery()));
                return;
            }
            var call = PATH.matcher(path);
            if (!call.matches()) {
                send(exchange, problem(404, "not-found", null));
                return;
            }
            var draft = drafts.get(call.group(1));
            if (draft != null) {
                draft.calls.add(call.group(2));
                draft.status = draft.becomes.getOrDefault(call.group(2), draft.status);
            }
            var answer = switch (call.group(2)) {
                case "start" -> start(draft, body);
                case "ready" -> ready(draft, body);
                default -> refused(draft, body);
            };
            if (draft != null && call.group(2).equals("ready") && draft.losesAnswersToReady-- > 0) {
                return;                                                // the connection ends without a word
            }
            send(exchange, answer);
        }
    }

    /** Two at a time; "next" is whatever we like. */
    private Answer waiting(String query) {
        int from = query == null ? 0 : Integer.parseInt(query.replace("after=", "").replace("+ & next ", ""));
        var items = waiting.stream().skip(from).limit(2).map(id -> Map.of("draftId", id.toString(), "uploadedAt", "2027-01-02T10:00:00Z")).toList();
        return new Answer(200, JSON.writeValueAsString(Map.of("items", items))
                .replaceFirst("}$", ",\"next\":" + (waiting.size() > from + 2 ? "\"+ & next " + (from + 2) + "\"" : "null") + "}"));
    }

    private static synchronized Answer start(Draft draft, String body) {
        var run = body.isEmpty() ? "" : JSON.readTree(body).path("run").asString("");
        if (run.isEmpty() || run.length() > 100) {
            return problem(400, "invalid-request", null);
        }
        if (draft == null || draft.status.equals("discarded")) {
            return new Answer(200, "{\"start\":false,\"reason\":\"unknown-draft\"}");
        }
        if (MAY_START.contains(draft.status)) {
            draft.status = "processing";
            draft.runs.add(run);
            return new Answer(200, "{\"start\":true,\"ownerId\":\"ben\",\"kind\":\"" + draft.kind + "\",\"sizeBytes\":1,"
                    + "\"uploadedAt\":\"2027-01-02T10:00:00Z\",\"more\":1,\"runs\":" + draft.runs.size() + "}");
        }
        return switch (draft.status) {
            case "posted" -> new Answer(200, "{\"start\":false,\"reason\":\"already-posted\"}");
            case "refused" -> new Answer(200, "{\"start\":false,\"reason\":\"already-refused\"}");
            default -> problem(409, "draft-not-uploaded", draft.status);
        };
    }

    private static synchronized Answer ready(Draft draft, String body) throws IOException {
        var problems = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(Files.readString(Path.of("../contracts/schemas/ready.schema.json")), InputFormat.JSON)
                .validate(body, InputFormat.JSON);
        if (!problems.isEmpty()) {
            return new Answer(400, "{\"code\":\"invalid-request\",\"detail\":" + JSON.writeValueAsString(problems.toString()) + "}");
        }
        if (draft == null) {
            return problem(404, "not-found", null);
        }
        boolean created = draft.status.equals("processing");
        if (created) {
            draft.report = JSON.readTree(body).path("media");
            draft.postId = UUID.randomUUID().toString();
            draft.status = "posted";
        }
        return draft.status.equals("posted") ? new Answer(200, "{\"postId\":\"" + draft.postId + "\",\"created\":" + created + "}") : no(draft);
    }

    private static synchronized Answer refused(Draft draft, String body) {
        if (draft == null) {
            return problem(404, "not-found", null);
        }
        if (draft.status.equals("processing")) {
            draft.report = JSON.readTree(body);
            draft.status = "refused";
        }
        return draft.status.equals("refused") ? new Answer(200, "") : no(draft);
    }

    private static Answer no(Draft draft) {
        return problem(409, Set.of("posted", "refused", "discarded").contains(draft.status) ? "draft-closed" : "draft-not-uploaded", draft.status);
    }

    private static Answer problem(int status, String code, String draftStatus) {
        return new Answer(status, "{\"status\":" + status + ",\"code\":\"" + code + "\""
                + (draftStatus == null ? "" : ",\"draftStatus\":\"" + draftStatus + "\"") + "}");
    }

    private static void send(HttpExchange exchange, Answer answer) throws IOException {
        var bytes = answer.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", answer.status() < 400 ? "application/json" : "application/problem+json");
        exchange.sendResponseHeaders(answer.status(), bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            exchange.getResponseBody().write(bytes);
        }
    }
}
