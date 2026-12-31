package com.engineeringwithspringboot.showcase.uber.city.support;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;

/** Kerbline as a phone sees it: the public API by contracts/, in memory, with a say over each answer. */
public final class FakeKerbline implements AutoCloseable {

    /** @param at in milliseconds, of a clock that only goes on */
    public record Request(long at, String who, String method, String path, JsonNode body, String traceparent, String length) {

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

    public static final class Ride {
        public final String id = UUID.randomUUID().toString();
        public volatile String status = "MATCHING";
        public volatile String driver;
        public volatile String rider;

        private String json() {
            return "{\"rideId\":\"" + id + "\",\"status\":\"" + status + "\",\"pickup\":{\"lat\":-26.2,\"lng\":28.05},"
                    + "\"destination\":{\"lat\":-26.25,\"lng\":28.05}}";
        }

        private boolean underWay() {
            return List.of("MATCHING", "MATCHED", "PICKED_UP").contains(status);
        }
    }

    private record Offer(String id, Ride ride, Instant expiresAt) {
    }

    public final List<Request> requests = new CopyOnWriteArrayList<>();
    public final Map<String, JsonNode> people = new ConcurrentHashMap<>();
    public final Map<String, Ride> rides = new ConcurrentHashMap<>();              // by id
    private final Map<String, Offer> offers = new ConcurrentHashMap<>();           // by driver
    private final Map<String, String> fares = new ConcurrentHashMap<>();           // by id: whose
    /** Asked before anything else: an answer, or null to go on as usual. */
    public volatile Function<Request, Reply> instead = request -> null;
    /** Asked afterwards: the answer that gets lost. */
    public volatile Function<Request, Boolean> lose = request -> false;
    private final HttpServer server;

    public FakeKerbline() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 512);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public List<Request> requests(String who, String method, String path) {
        return requests.stream().filter(request -> request.who().matches(who) && request.is(method, path)).toList();
    }

    public List<Request> pings(String who) {
        return requests(who, "POST", "/api/driver/position");
    }

    /** From now on this driver's screen has an offer. The id. */
    public String offer(String driver, int seconds) {
        var offer = new Offer(UUID.randomUUID().toString(), new Ride(), Instant.now().plusSeconds(seconds));
        offers.put(driver, offer);
        return offer.id();
    }

    /** This driver is on a ride. */
    public Ride ride(String driver, String status) {
        var ride = new Ride();
        ride.driver = driver;
        ride.status = status;
        rides.put(ride.id, ride);
        return ride;
    }

    private void handle(HttpExchange exchange) throws IOException {
        var bytes = exchange.getRequestBody().readAllBytes();
        var headers = exchange.getRequestHeaders();
        var request = new Request(System.nanoTime() / 1_000_000, headers.getFirst("X-Acting-As"), exchange.getRequestMethod(),
                exchange.getRequestURI().toString(), bytes.length == 0 ? null : Api.JSON.readTree(bytes), headers.getFirst("traceparent"),
                headers.getFirst("Content-Length"));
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
        var who = request.who();
        var last = request.path().substring(request.path().lastIndexOf('/') + 1);
        if (request.is("PUT", "/api/me")) {
            if (people.containsKey(who) && people.get(who).has("car") != request.body().has("car")) {
                return Reply.problem(400, "invalid-request");             // once a rider, always a rider
            }
            people.put(who, request.body());
            return new Reply(200, "{}");
        }
        if (request.is("POST", "/api/driver/(position|off-duty)")) {
            return new Reply(204, "");
        }
        if (!people.containsKey(who)) {
            return Reply.problem(401, "person-unknown");
        }
        if (request.path().startsWith("/api/driver") && !people.get(who).has("car")) {
            return Reply.problem(403, "drivers-only");
        }
        if (request.is("GET", "/api/driver") || request.is("POST", "/api/driver/back")) {
            return driverNow(who);
        }
        if (request.is("PUT", "/api/driver/offers/.*")) {
            var offer = offers.get(who);
            var accepted = rides.values().stream().anyMatch(ride -> who.equals(ride.driver) && ride.status.equals("MATCHED"));
            if (request.body().get("answer").asString().equals("DECLINE")) {
                offers.remove(who);
            } else if (offer != null && offer.id().equals(last) && offer.expiresAt().isAfter(Instant.now())) {
                offer.ride().driver = who;
                offer.ride().status = "MATCHED";
                rides.put(offer.ride().id, offer.ride());
                offers.remove(who);
            } else if (!accepted) {
                return Reply.problem(409, "offer-over");
            }
            return driverNow(who);
        }
        if (request.is("POST", "/api/fares")) {
            var id = UUID.randomUUID().toString();
            fares.put(id, who);
            return new Reply(201, "{\"fareId\":\"" + id + "\"}");
        }
        if (request.is("POST", "/api/rides")) {
            var fare = request.body().get("fareId").asString();
            var ride = rides.computeIfAbsent(fare, f -> new Ride());
            ride.rider = who;
            rides.put(ride.id, ride);
            return who.equals(fares.get(fare)) ? new Reply(201, ride.json()) : Reply.problem(404, "not-found");
        }
        if (request.is("GET", "/api/rides/current")) {
            var ride = rides.values().stream().filter(r -> who.equals(r.rider) && r.underWay()).findFirst();
            return new Reply(200, "{\"ride\":" + ride.map(Ride::json).orElse("null") + "}");
        }
        if (request.path().startsWith("/api/rides/")) {
            var ride = rides.get(request.path().split("/")[3]);
            if (ride == null || !who.equals(ride.rider) && !who.equals(ride.driver)) {
                return Reply.problem(404, "not-found");
            }
            if (last.equals("pickup") || last.equals("complete")) {
                var from = last.equals("pickup") ? "MATCHED" : "PICKED_UP";
                var to = last.equals("pickup") ? "PICKED_UP" : "COMPLETED";
                if (!ride.status.equals(from) && !ride.status.equals(to)) {
                    return Reply.problem(409, "ride-changed");
                }
                ride.status = to;
            }
            return new Reply(200, last.equals("car") ? "{\"position\":null}" : ride.json());
        }
        return Reply.problem(404, "not-found");
    }

    private Reply driverNow(String who) {
        var now = Instant.now();
        var offer = offers.get(who);
        var ride = rides.values().stream().filter(r -> who.equals(r.driver) && !r.status.equals("MATCHING") && r.underWay()).findFirst();
        return new Reply(200, "{\"offer\":" + (offer == null || offer.expiresAt().isBefore(now) ? "null"
                : "{\"offerId\":\"" + offer.id() + "\",\"expiresAt\":\"" + offer.expiresAt() + "\"}")
                + ",\"ride\":" + ride.map(Ride::json).orElse("null") + ",\"restingUntil\":null,\"serverTime\":\"" + now + "\",\"facts\":[]}");
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
