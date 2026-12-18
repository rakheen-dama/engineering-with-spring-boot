package com.engineeringwithspringboot.showcase.digitalwallet.funding.support;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Another service, played on a port of its own. What it does is the subclass's; how a call goes wrong is said by the test,
 * per operation and per whoever it is about ({@link #on}).
 */
public abstract class Stub {

    protected static final JsonMapper JSON = JsonMapper.builder().build();

    public record Answer(int status, Object body) {
        public static Answer problem(int status, String code) {
            return new Answer(status, Map.of("title", "x", "status", status, "detail", "x", "code", code));
        }
    }

    /** What happens around the effect of a call. */
    public interface Reaction {
        Answer to(Supplier<Answer> effect) throws Exception;
    }

    /** A call stops here until the test lets it go on; by itself after 20 s. */
    public static final class Gate implements AutoCloseable {
        private final CountDownLatch arrived = new CountDownLatch(1);
        private final CountDownLatch open = new CountDownLatch(1);

        private volatile boolean dropped;

        /** False: the call got lost on its way. */
        boolean pass() throws InterruptedException {
            arrived.countDown();
            open.await(20, TimeUnit.SECONDS);
            return !dropped;
        }

        /** Whoever called is gone, and what had not arrived yet never does. */
        public void drop() {
            dropped = true;
            close();
        }

        public void awaitArrival() {
            try {
                if (!arrived.await(15, TimeUnit.SECONDS)) {
                    throw new AssertionError("nobody came");
                }
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }

        public void letGo() {
            open.countDown();
        }

        @Override
        public void close() {
            letGo();
        }
    }

    private final Map<String, Reaction> reactions = new ConcurrentHashMap<>();
    private final List<Gate> gates = new CopyOnWriteArrayList<>();
    /** Every call in the order it came: "operation who". */
    public final List<String> calls = new CopyOnWriteArrayList<>();
    private final Map<String, String> traces = new ConcurrentHashMap<>();
    private final ThreadLocal<String> traceparent = new ThreadLocal<>();
    private final HttpServer server;

    @SuppressWarnings("this-escape")                    // no call comes before its subclass is ready
    protected Stub() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 200);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            try (exchange) {
                traceparent.set(exchange.getRequestHeaders().getFirst("traceparent"));
                var sent = exchange.getRequestBody().readAllBytes();
                var answer = handle(exchange, sent.length == 0 ? null : JSON.readTree(sent));
                var bytes = JSON.writeValueAsString(answer.body()).getBytes(UTF_8);
                exchange.getResponseHeaders().set("Content-Type",
                        answer.status() < 400 ? "application/json" : "application/problem+json");
                exchange.sendResponseHeaders(answer.status(), bytes.length);
                exchange.getResponseBody().write(bytes);
            } catch (Exception e) {
                throw new IOException(e);
            }
        });
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    protected abstract Answer handle(HttpExchange exchange, JsonNode body) throws Exception;

    protected Answer react(String operation, String who, Supplier<Answer> effect) throws Exception {
        calls.add(operation + " " + who);
        var trace = traceparent.get();
        if (trace != null) {
            traces.put(operation + " " + who, trace);
        }
        Supplier<Answer> one = () -> {
            synchronized (this) {
                return effect.get();
            }
        };
        var reaction = reactions.getOrDefault(operation + " " + who, reactions.get(operation));
        return reaction == null ? one.get() : reaction.to(one);
    }

    public long calls(String operation, String who) {
        return calls.stream().filter((operation + " " + who)::equals).count();
    }

    /** The {@code traceparent} of the last such call. */
    public String trace(String operation, String who) {
        return traces.get(operation + " " + who);
    }

    // ── how calls go wrong ──

    public void on(String operation, String who, Reaction reaction) {
        reactions.put(operation + " " + who, reaction);
    }

    /** Whoever it is about. */
    public void on(String operation, Reaction reaction) {
        reactions.put(operation, reaction);
    }

    public void normal(String operation, String who) {
        reactions.remove(operation + " " + who);
    }

    /** Opens every gate and forgets every reaction. */
    public void reset() {
        reactions.clear();
        gates.forEach(Gate::close);
        gates.clear();
    }

    /** It does what it is asked and gives no answer. */
    public static Reaction answerLost() {
        return effect -> {
            effect.get();
            return Answer.problem(504, "network-quiet");
        };
    }

    /** It never gets the request. */
    public static Reaction unreached() {
        return effect -> Answer.problem(503, "busy");
    }

    public static Reaction refusal(int status, String code) {
        return effect -> Answer.problem(status, code);
    }

    /** Only the first call meets {@code reaction}. */
    public static Reaction once(Reaction reaction) {
        var first = new java.util.concurrent.atomic.AtomicBoolean(true);
        return effect -> first.getAndSet(false) ? reaction.to(effect) : effect.get();
    }

    /** The first call stops before it does anything. */
    public Gate stopBefore(String operation, String who) {
        var gate = gate();
        on(operation, who, once(effect -> {
            return gate.pass() ? effect.get() : Answer.problem(503, "busy");
        }));
        return gate;
    }

    /** The first call has had its effect; its answer stops. */
    public Gate stopAfter(String operation, String who) {
        var gate = gate();
        on(operation, who, once(effect -> {
            var answer = effect.get();
            gate.pass();
            return answer;
        }));
        return gate;
    }

    private Gate gate() {
        var gate = new Gate();
        gates.add(gate);
        return gate;
    }

    protected static Map<String, Object> map(Object... keysAndValues) {
        var map = new LinkedHashMap<String, Object>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }
}
