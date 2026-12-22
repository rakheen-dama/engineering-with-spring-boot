package com.engineeringwithspringboot.showcase.strava.companions.support;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Fellmark as a phone sees it: the public API by contracts/, in memory, with a say over each answer. */
public final class PublicApi implements AutoCloseable {

    private static final JsonMapper JSON = JsonMapper.shared();

    public record Request(String who, String method, String path, JsonNode body) {

        public boolean is(String method, String path) {
            return this.method.equals(method) && this.path.matches(path);
        }
    }

    public record Reply(int status, String body) {

        /** The connection breaks instead. */
        public static final Reply NONE = new Reply(0, "");

        public static Reply problem(int status, String code) {
            return new Reply(status, "{\"status\":" + status + ",\"code\":\"" + code + "\"}");
        }
    }

    public record Saved(String who, JsonNode complete, List<Double> lat, List<Double> lon, List<Long> at) {
    }

    public final List<Request> requests = new CopyOnWriteArrayList<>();
    public final Map<String, JsonNode> athletes = new ConcurrentSkipListMap<>();
    public final Map<String, Integer> yeses = new ConcurrentSkipListMap<>();               // and how often each was said
    public final Map<String, Saved> saved = new ConcurrentSkipListMap<>();                 // by activity id
    private final Map<String, TreeMap<Integer, JsonNode>> chunks = new ConcurrentHashMap<>();
    /** Asked before anything else: an answer, or null to go on as usual. */
    public volatile Function<Request, Reply> instead = request -> null;
    /** Asked afterwards: the answer that gets lost. */
    public volatile Function<Request, Boolean> lose = request -> false;
    private final HttpServer server;

    public PublicApi() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
    }

    public URI uri() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    public List<Request> requests(String method, String path) {
        return requests.stream().filter(request -> request.is(method, path)).toList();
    }

    /** The database is a new one. */
    public synchronized void forgetEverything() {
        athletes.clear();
        yeses.clear();
        saved.clear();
        chunks.clear();
        requests.clear();
    }

    private void handle(HttpExchange exchange) throws IOException {
        var bytes = exchange.getRequestBody().readAllBytes();
        var request = new Request(exchange.getRequestHeaders().getFirst("X-Acting-As"), exchange.getRequestMethod(),
                exchange.getRequestURI().toString(), bytes.length == 0 ? null : JSON.readTree(bytes));
        var rule = instead;                                        // the one that held when the request came
        requests.add(request);
        var reply = rule.apply(request);
        if (reply == null) {
            reply = answer(request);
        }
        if (reply == Reply.NONE || lose.apply(request)) {
            exchange.close();
            return;
        }
        var body = reply.body().getBytes(UTF_8);
        exchange.getResponseHeaders().add("Content-Type", reply.status() < 400 ? "application/json" : "application/problem+json");
        exchange.sendResponseHeaders(reply.status(), body.length == 0 ? -1 : body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private synchronized Reply answer(Request request) {
        var path = request.path().split("[/?]");                   // "", api, athletes, {id}, activities, {id}, points, {first}
        var who = request.who();
        if (request.is("PUT", "/api/athletes/[a-z]+") && path[3].equals(who)) {
            athletes.put(who, request.body());
            return new Reply(200, "{}");
        }
        if (who == null || !athletes.containsKey(who) && !request.path().endsWith("/live")) {
            return Reply.problem(401, "person-unknown");
        }
        if (request.is("GET", "/api/athletes\\?ids=.*")) {
            return new Reply(200, "{\"items\":[]}");
        }
        if (request.is("PUT", "/api/friends/[a-z]+")) {
            if (!athletes.containsKey(path[3])) {
                return Reply.problem(404, "not-found");
            }
            yeses.merge(who + " " + path[3], 1, Integer::sum);
            return new Reply(200, "{}");
        }
        if (!path[3].equals(who)) {
            return Reply.problem(403, "not-yours");
        }
        if (request.is("PUT", ".*/points/\\d+")) {
            chunks.computeIfAbsent(path[5], id -> new TreeMap<>()).putIfAbsent(Integer.valueOf(path[7]), request.body());
            return new Reply(204, "");
        }
        if (request.is("PUT", "/api/athletes/[a-z]+/activities/[0-9a-f-]+")) {
            return complete(who, path[5], request.body());
        }
        return request.is("POST", ".*/live") ? new Reply(204, "") : Reply.problem(404, "not-found");
    }

    private Reply complete(String who, String id, JsonNode complete) {
        if (!saved.containsKey(id)) {
            var lat = new ArrayList<Double>();
            var lon = new ArrayList<Double>();
            var at = new ArrayList<Long>();
            for (var chunk : chunks.getOrDefault(id, new TreeMap<>()).entrySet()) {
                int skip = at.size() - chunk.getKey();
                for (int i = Math.max(0, skip); skip >= 0 && i < chunk.getValue().get("at").size(); i++) {
                    lat.add(chunk.getValue().get("lat").get(i).asDouble());
                    lon.add(chunk.getValue().get("lon").get(i).asDouble());
                    at.add(chunk.getValue().get("at").get(i).asLong());
                }
            }
            if (at.size() < complete.get("points").asInt()) {
                return new Reply(409, "{\"status\":409,\"code\":\"points-missing\",\"missingFrom\":" + at.size() + "}");
            }
            saved.put(id, new Saved(who, complete, lat, lon, at));
        }
        return new Reply(200, "{\"activityId\":\"" + id + "\",\"state\":\"COMPLETE\"}");
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
