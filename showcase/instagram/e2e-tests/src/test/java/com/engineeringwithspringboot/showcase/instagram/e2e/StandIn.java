package com.engineeringwithspringboot.showcase.instagram.e2e;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;
import org.awaitility.Awaitility;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What samples.py sees of Halfstop: the public API and the upload door, by the contracts, in memory and at one address. */
final class StandIn implements AutoCloseable {

    private static final int PART = 5_242_880;
    private static final List<String> PEOPLE = List.of("ana", "ben", "cleo", "dan", "the-gallery");
    private static final JsonMapper JSON = JsonMapper.shared();

    static final class Draft {
        String id;
        String owner;
        String announced;
        String fingerprint;
        long size;
        String status = "uploading";
        String postId;
        final Map<Integer, byte[]> parts = new TreeMap<>();

        int count() {
            return (int) Math.ceilDiv(size, PART);
        }

        boolean whole() {
            var file = new ByteArrayOutputStream();
            parts.values().forEach(file::writeBytes);
            return file.size() == size && Photo.fingerprint(file.toByteArray()).equals(fingerprint);
        }
    }

    final Map<String, Draft> drafts = new ConcurrentSkipListMap<>();
    final Map<String, String> posts = new ConcurrentSkipListMap<>();                  // who, by id
    final Set<String> follows = new ConcurrentSkipListSet<>();                         // reader>author
    final List<String> changes = new CopyOnWriteArrayList<>();
    volatile IntConsumer whenPosted = posted -> { };
    volatile int revision;
    volatile boolean processes = true;
    volatile boolean breaksOff;
    volatile int doorRefusesAfter = Integer.MAX_VALUE;
    volatile int partsTaken;
    volatile boolean toldTheDoorWho;
    private final HttpServer server;

    StandIn() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 64);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/api/", this::api);
        server.createContext("/halfstop/uploads/", this::door);
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    void reset() {
        drafts.clear();
        posts.clear();
        follows.clear();
        changes.clear();
        revision = 0;
    }

    void await(BooleanSupplier until) {
        Awaitility.await().atMost(Duration.ofSeconds(60)).until(until::getAsBoolean);
    }

    String post(String who) {
        var id = UUID.randomUUID().toString();
        posts.put(id, who);
        return id;
    }

    Draft announce(String who, String key, long size) {
        var draft = new Draft();
        draft.id = draftId(who, key);
        draft.owner = who;
        draft.size = size;
        drafts.put(draft.id, draft);
        return draft;
    }

    /** contracts/drafts.md, "The draft's id". */
    private static String draftId(String who, String key) {
        try {
            var hash = MessageDigest.getInstance("SHA-256").digest((who + "\n" + key).getBytes(UTF_8));
            hash[6] = (byte) (hash[6] & 0x0f | 0x80);
            hash[8] = (byte) (hash[8] & 0x3f | 0x80);
            var bits = ByteBuffer.wrap(hash);
            return new UUID(bits.getLong(), bits.getLong()).toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private synchronized void door(HttpExchange exchange) throws IOException {
        var body = exchange.getRequestBody().readAllBytes();
        toldTheDoorWho |= exchange.getRequestHeaders().containsKey("X-Acting-As");
        if (doorRefusesAfter-- <= 0) {
            answer(exchange, 403, Map.of("Code", "SignatureDoesNotMatch", "SignatureProvided", "SIGNATURE"));
            return;
        }
        int part = Integer.parseInt(exchange.getRequestURI().getQuery().replaceAll(".*partNumber=(\\d+).*", "$1"));
        drafts.get(exchange.getRequestURI().getPath().substring("/halfstop/uploads/".length())).parts.put(part, body);
        partsTaken++;
        exchange.getResponseHeaders().add("ETag", "\"" + part + "-" + body.length + "\"");
        answer(exchange, 200, Map.of());
    }

    private synchronized void api(HttpExchange exchange) throws IOException {
        var body = exchange.getRequestBody().readAllBytes();
        var who = exchange.getRequestHeaders().getFirst("X-Acting-As");
        var path = exchange.getRequestURI().getPath().split("/");
        var asked = exchange.getRequestMethod() + " " + String.join("/", Arrays.copyOfRange(path, 2, path.length));
        if (breaksOff && !asked.equals("GET people")) {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 500);
            exchange.getResponseBody().write("{\"total\":".getBytes(UTF_8));
            exchange.getResponseBody().flush();
            exchange.close();
        } else if (asked.equals("GET people")) {
            answer(exchange, 200, Map.of("items", PEOPLE.stream().map(person -> Map.of("id", person, "following",
                    follows.stream().filter(follow -> follow.startsWith(person + ">")).count())).toList()));
        } else if (asked.matches("PUT people/[a-z-]+/follow")) {
            follows.add(who + ">" + path[3]);
            changes.add("follow " + who + ">" + path[3]);
            answer(exchange, 200, Map.of());
        } else if (asked.matches("GET people/[a-z-]+/posts")) {
            var theirs = posts.entrySet().stream().filter(post -> post.getValue().equals(path[3])).map(post -> Map.of("id", post.getKey())).toList();
            answer(exchange, 200, Map.of("items", theirs, "total", theirs.size()));
        } else if (asked.equals("GET feed/newest")) {
            answer(exchange, 200, Map.of("items", List.of(), "revision", revision, "partial", false));
        } else if (asked.equals("GET drafts")) {
            answer(exchange, 200, Map.of("items", drafts.values().stream().filter(draft -> draft.owner.equals(who)).map(this::view).toList()));
        } else if (asked.equals("POST drafts")) {
            announce(exchange, who, JSON.readTree(body));
        } else {
            draft(exchange, asked.split("/", 3).length > 2 ? asked.split("/", 3)[2] : "", exchange.getRequestMethod(), who, drafts.get(path[3]), body);
        }
    }

    private void announce(HttpExchange exchange, String who, JsonNode file) throws IOException {
        var key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
        if (key == null || !key.matches("[A-Za-z0-9_-]{16,64}") || file.size() != 4) {
            answer(exchange, 400, Map.of("code", "invalid-request"));
            return;
        }
        var earlier = drafts.get(draftId(who, key));
        if (earlier != null) {
            answer(exchange, file.toString().equals(earlier.announced) ? 200 : 400, view(earlier));
            return;
        }
        var draft = announce(who, key, file.required("sizeBytes").asLong());
        draft.announced = file.toString();
        draft.fingerprint = file.required("fingerprint").asString();
        changes.add("draft " + draft.id);
        answer(exchange, 201, view(draft));
    }

    private void draft(HttpExchange exchange, String what, String method, String who, Draft draft, byte[] body) throws IOException {
        if (draft == null || !draft.owner.equals(who)) {
            answer(exchange, 404, Map.of("code", "not-found"));
        } else if (what.isEmpty()) {
            var now = view(draft);
            if (processes && draft.status.equals("processing")) {                       // the next one who asks finds it posted
                draft.status = "posted";
                draft.postId = post(who);
                whenPosted.accept(posts.size());
            }
            answer(exchange, 200, now);
        } else if (!draft.status.equals("uploading") && !what.equals("finish")) {
            answer(exchange, 409, Map.of("code", "draft-finished"));
        } else if (what.equals("upload")) {
            answer(exchange, 200, Map.of("partBytes", PART, "parts", draft.count(), "missing",
                    IntStream.rangeClosed(1, draft.count()).filter(part -> !draft.parts.containsKey(part)).boxed().toList()));
        } else if (what.equals("addresses")) {
            var parts = JSON.readTree(body).required("parts").valueStream().map(part -> Map.of("part", part.asInt(), "url",
                    url() + "/halfstop/uploads/" + draft.id + "?partNumber=" + part.asInt() + "&uploadId=u&X-Amz-Signature=SIGNATURE")).toList();
            answer(exchange, 200, Map.of("items", parts));
        } else if (what.startsWith("parts/")) {
            answer(exchange, 200, Map.of());
        } else if (draft.whole()) {
            if (draft.status.equals("uploading")) {
                draft.status = "processing";
            }
            answer(exchange, 202, view(draft));
        } else {
            answer(exchange, 409, Map.of("code", "parts-missing"));
        }
    }

    private Map<String, Object> view(Draft draft) {
        var view = new HashMap<String, Object>();
        view.put("id", draft.id);
        view.put("status", draft.status);
        view.put("postId", draft.postId);
        view.put("refusal", null);
        view.put("upload", draft.status.equals("uploading") ? Map.of("parts", draft.count(), "stored", draft.parts.size()) : null);
        return view;
    }

    private static void answer(HttpExchange exchange, int status, Map<String, ?> body) throws IOException {
        var bytes = JSON.writeValueAsBytes(body);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
