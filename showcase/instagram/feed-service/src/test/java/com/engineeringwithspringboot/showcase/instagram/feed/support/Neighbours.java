package com.engineeringwithspringboot.showcase.instagram.feed.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.engineeringwithspringboot.showcase.instagram.feed.PostRef;
import com.engineeringwithspringboot.showcase.instagram.feed.UuidV7;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;

/**
 * follow-service and post-service, as contracts/openapi/internal-api.yaml has them: as strict with what they are asked, and answering from
 * memory. Both can be stopped, frozen, made to refuse, or held at one question.
 */
public final class Neighbours {

    public static final String AT_FOLLOW_SERVICE = "test-token-at-follow-service";
    public static final String AT_POST_SERVICE = "test-token-at-post-service";

    private record Answer(int status, String body) {

        static Answer ok(Object body) {
            return new Answer(200, Api.JSON.writeValueAsString(body));
        }

        static Answer problem(int status, String code) {
            return new Answer(status, Api.JSON.writeValueAsString(Map.of("status", status, "code", code)));
        }
    }

    /** One of the two. */
    public final class Neighbour {

        private final String token;
        private final int port;
        private volatile HttpServer server;
        private volatile Answer instead;
        private volatile String insteadOf;
        private volatile String frozen = "";
        private volatile CountDownLatch thaw = new CountDownLatch(0);
        private volatile boolean trickling;

        private Neighbour(String token) {
            this.token = token;
            this.port = Containers.freePort();
            start();
        }

        public String url() {
            return "http://127.0.0.1:" + port;
        }

        /** Nobody listens. */
        public void stop() {
            server.stop(0);
        }

        public void start() {
            try {
                server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 200);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/", this::handle);
            server.start();
        }

        /** It takes the question and says nothing. */
        public void freeze() {
            freeze(".*");
        }

        /** Only to these questions. */
        public void freeze(String which) {
            frozen = which;
            thaw = new CountDownLatch(1);
        }

        /** The answer comes, a byte every 100 ms: no single silence is long. */
        public void trickle() {
            trickling = true;
        }

        public void refuse(int status) {
            refuse(status, ".*");
        }

        /** Only these questions. */
        public void refuse(int status, String which) {
            insteadOf = which;
            instead = Answer.problem(status, "test");
        }

        /** As if nothing had been. */
        public void well() {
            thaw.countDown();
            instead = null;
            trickling = false;
        }

        private void handle(HttpExchange exchange) throws IOException {
            var question = exchange.getRequestMethod() + " " + exchange.getRequestURI();
            try (exchange) {
                var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                asked.add(question);
                boolean tooLarge = body.length() > (question.equals("POST /internal/authors/posts") ? 40 : 16) * 1024;
                traces.put(question, String.valueOf(exchange.getRequestHeaders().getFirst("traceparent")));
                if (question.matches(frozen)) {
                    thaw.await(30, TimeUnit.SECONDS);
                }
                var refusal = instead;
                var answer = refusal != null && question.matches(insteadOf) ? refusal
                        : tooLarge ? Answer.problem(413, "body-too-large")
                        : !token.equals(exchange.getRequestHeaders().getFirst("X-Caller-Token")) ? Answer.problem(401, "caller-unknown")
                        : answer(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), query(exchange), body);
                held.forEach((which, what) -> {
                    if (question.matches(which)) {
                        what.accept(question);
                    }
                });
                exchange.getResponseHeaders().set("Content-Type", answer.status() == 200 ? "application/json" : "application/problem+json");
                var bytes = answer.body().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(answer.status(), bytes.length);
                for (int i = 0; trickling && i < bytes.length - 1; i++) {
                    exchange.getResponseBody().write(bytes, i, 1);
                    exchange.getResponseBody().flush();
                    Thread.sleep(100);
                }
                exchange.getResponseBody().write(bytes, trickling ? bytes.length - 1 : 0, trickling ? 1 : bytes.length);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public final Neighbour followService = new Neighbour(AT_FOLLOW_SERVICE);
    public final Neighbour postService = new Neighbour(AT_POST_SERVICE);

    private final Set<String> people = ConcurrentHashMap.newKeySet();
    private final Set<String> popular = ConcurrentHashMap.newKeySet();
    private final Map<String, NavigableSet<String>> follows = new ConcurrentHashMap<>();
    private final Map<String, NavigableSet<String>> posts = new ConcurrentHashMap<>();
    private final Map<String, String> authors = new ConcurrentHashMap<>();
    private final List<String> asked = new CopyOnWriteArrayList<>();
    private final Map<String, String> traces = new ConcurrentHashMap<>();
    private final Map<String, Consumer<String>> held = new ConcurrentHashMap<>();

    // ── What is so ──

    public void person(String id) {
        people.add(id);
    }

    public void popular(String id) {
        popular.add(id);
    }

    public void follow(String reader, String author) {
        follows.computeIfAbsent(reader, r -> new ConcurrentSkipListSet<>()).add(author);
    }

    public void unfollow(String reader, String author) {
        follows.getOrDefault(reader, new TreeSet<>()).remove(author);
    }

    public boolean follows(String reader, String author) {
        return follows.getOrDefault(reader, new TreeSet<>()).contains(author);
    }

    public PostRef post(String author, Instant at) {
        var random = UUID.randomUUID();
        var id = UuidV7.firstAt(at).substring(0, 15) + random.toString().substring(15);
        return post(author, id);
    }

    public PostRef post(String author, String id) {
        posts.computeIfAbsent(author, a -> new ConcurrentSkipListSet<>(Comparator.reverseOrder())).add(id);
        authors.put(id, author);
        return new PostRef(id, author);
    }

    /** Nobody finds it any more. */
    public void forget(PostRef post) {
        posts.get(post.authorId()).remove(post.postId());
        authors.remove(post.postId());
    }

    // ── What they were asked ──

    /** Questions so far that match, e.g. {@code "GET /internal/people/ana.*"}. */
    public List<String> asked(String which) {
        return asked.stream().filter(question -> question.matches(which)).toList();
    }

    /** The trace a question came with. */
    public String trace(String question) {
        return traces.get(question);
    }

    /** Before such an answer leaves, and after it was decided what it says. */
    public AutoCloseable before(String which, Runnable what) {
        held.put(which, question -> what.run());
        return () -> held.remove(which);
    }

    // ── Answers ──

    private Answer answer(String method, String path, Map<String, String> query, String body) {
        var at = path.substring(1).split("/");
        if (method.equals("POST") && path.equals("/internal/posts/batch")) {
            var ids = ids(Api.JSON.readTree(body), "postIds", 100, Set.of("postIds"));
            return ids == null ? Answer.problem(400, "invalid-request") : Answer.ok(Map.of("items", ids.stream().filter(authors::containsKey)
                    .map(this::shown).toList(), "cache", Map.of("node", 2, "hits", ids.size(), "loaded", 0)));
        }
        if (method.equals("POST") && path.equals("/internal/authors/posts")) {
            var question = Api.JSON.readTree(body);
            var ids = ids(question, "authorIds", 1_000, Set.of("authorIds", "before", "limit"));
            int limit = question.path("limit").asInt(0);
            return ids == null || limit < 1 || limit > 200 ? Answer.problem(400, "invalid-request")
                    : refs(ids.stream().map(a -> posts.getOrDefault(a, new TreeSet<>())), question.path("before").asString(null), limit);
        }
        int limit = Integer.parseInt(query.getOrDefault("limit", "0"));
        if (method.equals("GET") && at.length == 4 && at[1].equals("authors") && at[3].equals("posts")) {
            return limit < 1 || limit > 200 ? Answer.problem(400, "invalid-request")
                    : refs(Stream.of(posts.getOrDefault(at[2], new TreeSet<>())), query.get("before"), limit);
        }
        if (!method.equals("GET") || !at[1].equals("people")) {
            return Answer.problem(404, "not-found");
        }
        var person = at[2];
        if (at.length == 3) {
            return !people.contains(person) ? Answer.problem(404, "not-found")
                    : Answer.ok(Map.of("personId", person, "followers", followersOf(person).size(), "popular", popular.contains(person)));
        }
        if (at.length == 5) {
            return Answer.ok(Map.of("follows", follows(person, at[4]), "popular", popular.contains(at[4])));
        }
        var followed = follows.getOrDefault(person, new TreeSet<>());
        return switch (at[3]) {
            case "popular-following" -> Answer.ok(Map.of("personIds", followed.stream().filter(popular::contains).toList()));
            case "following" -> page(followed, query.get("after"), limit);
            case "followers" -> page(followersOf(person), query.get("after"), limit);
            default -> Answer.problem(404, "not-found");
        };
    }

    private List<String> followersOf(String author) {
        return follows.entrySet().stream().filter(e -> e.getValue().contains(author)).map(Map.Entry::getKey).sorted().toList();
    }

    private static Answer page(Collection<String> all, String after, int limit) {
        if (limit < 1 || limit > 1_000) {
            return Answer.problem(400, "invalid-request");
        }
        var left = all.stream().filter(id -> after == null || id.compareTo(after) > 0).toList();
        var page = Api.JSON.createObjectNode();
        page.set("personIds", Api.JSON.valueToTree(left.subList(0, Math.min(limit, left.size()))));
        page.put("next", left.size() > limit ? left.get(limit - 1) : null);
        return Answer.ok(page);
    }

    private Answer refs(Stream<? extends Collection<String>> some, String before, int limit) {
        return Answer.ok(Map.of("items", some.flatMap(Collection::stream).filter(id -> before == null || id.compareTo(before) < 0)
                .sorted(Comparator.reverseOrder()).limit(limit).map(id -> Map.of("postId", id, "authorId", authors.get(id))).toList()));
    }

    private JsonNode shown(String id) {
        var post = Contracts.json("examples/post-photo.json").asObject();
        return post.put("id", id).put("authorId", authors.get(id)).put("createdAt", UuidV7.timeOf(id).toString());
    }

    /** Null: not what the contract allows. */
    private static List<String> ids(JsonNode question, String field, int most, Set<String> fields) {
        var ids = question.path(field);
        return !ids.isArray() || ids.size() > most || !fields.containsAll(question.propertyNames()) ? null
                : ids.valueStream().map(JsonNode::asString).toList();
    }

    private static Map<String, String> query(HttpExchange exchange) {
        var query = exchange.getRequestURI().getQuery();
        var values = new ConcurrentHashMap<String, String>();
        if (query != null) {
            Arrays.stream(query.split("&")).map(p -> p.split("=", 2)).forEach(p -> values.put(p[0], p[1]));
        }
        return values;
    }
}
