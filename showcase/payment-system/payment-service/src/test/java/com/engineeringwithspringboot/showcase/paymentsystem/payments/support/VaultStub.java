package com.engineeringwithspringboot.showcase.paymentsystem.payments.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** card-vault, as contracts/openapi/internal-api.yaml describes it. What it answers goes by the card token. */
public final class VaultStub {

    /** @param pause between two bytes of the body */
    public record Answer(int status, String contentType, String body, long pause) {

        public static final Answer APPROVED = json(200, """
                {"status":"approved","brand":"visa","last4":"4242","authCode":"014467","declineCode":null,
                 "cardErasedAfterMs":3,"aFieldFromTheFuture":1}""");
        public static final Answer DECLINED = json(200, """
                {"status":"declined","brand":"visa","last4":"0002","authCode":null,"declineCode":"card_declined",
                 "cardErasedAfterMs":4}""");
        public static final Answer NO_ANSWER = problem(504, "network-no-answer");
        public static final Answer TOKEN_USED = problem(422, "token-unusable");

        public static Answer json(int status, String body) {
            return new Answer(status, "application/json", body, 0);
        }

        public static Answer problem(int status, String code) {
            return new Answer(status, "application/problem+json", """
                    {"type":"about:blank","title":"t","status":%d,"detail":"d","code":"%s","reason":"used","brand":"visa","last4":"4242"}"""
                    .formatted(status, code), 0);
        }

        public Answer dribbled(long pause) {
            return new Answer(status, contentType, body, pause);
        }
    }

    /** Requests the vault has received and not answered yet. */
    public static final class Held {

        private final CompletableFuture<Answer> answer = new CompletableFuture<>();
        private final CountDownLatch arrived;

        private Held(int requests) {
            this.arrived = new CountDownLatch(requests);
        }

        public void awaitArrival() throws InterruptedException {
            if (!arrived.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError(arrived.getCount() + " requests never reached the vault");
            }
        }

        public void answer(Answer with) {
            answer.complete(with);
        }
    }

    private static final JsonMapper JSON = new JsonMapper();

    private final HttpServer server;
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final Map<String, Held> held = new ConcurrentHashMap<>();
    private final List<JsonNode> requests = new CopyOnWriteArrayList<>();

    public VaultStub() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/internal/authorizations", this::authorize);
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** A token whose charge gets this answer. */
    public String token(Answer answer) {
        var token = Ids.next("tok_");
        answers.put(token, answer);
        return token;
    }

    public String approved() {
        return token(Answer.APPROVED);
    }

    /** Holds the next {@code requests} with this token until the test answers them. */
    public Held hold(String token, int requests) {
        var gate = new Held(requests);
        held.put(token, gate);
        return gate;
    }

    /** How often the network would have been asked to charge this payment. */
    public long asked(String payment) {
        return requests.stream().filter(r -> payment.equals(r.path("order").asString())).count();
    }

    public List<JsonNode> requests(String payment) {
        return requests.stream().filter(r -> payment.equals(r.path("order").asString())).toList();
    }

    private void authorize(HttpExchange exchange) throws IOException {
        try (exchange) {
            var request = JSON.readTree(exchange.getRequestBody().readAllBytes());
            requests.add(request);
            var token = request.path("token").asString();
            var gate = held.get(token);
            Answer answer;
            if (!"test-token-payments_to_vault_token".equals(exchange.getRequestHeaders().getFirst("X-Caller-Token"))) {
                answer = Answer.problem(401, "caller-unknown");
            } else if (gate != null) {
                gate.arrived.countDown();
                answer = gate.answer.join();
            } else {
                answer = answers.getOrDefault(token, Answer.APPROVED);
            }
            var bytes = answer.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", answer.contentType());
            exchange.sendResponseHeaders(answer.status(), bytes.length);
            for (int i = 0; i < bytes.length && answer.pause() > 0; i++) {
                exchange.getResponseBody().write(bytes, i, 1);
                exchange.getResponseBody().flush();
                Thread.sleep(answer.pause());
            }
            if (answer.pause() == 0) {
                exchange.getResponseBody().write(bytes);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
