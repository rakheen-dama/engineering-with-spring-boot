package com.engineeringwithspringboot.topk.ingest;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.apache.kafka.common.KafkaException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonToken;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.exc.StreamConstraintsException;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /v1/views}: one view, or an array of them (players batch their beacons), with an
 * {@code Idempotency-Key} (episode 11), required: without one, a resend after a lost 202 would count twice. 202 once
 * Kafka has every view of the request ({@code acks=all}); 503 if it can't take them in time, so the player sends
 * them again, with the same key.
 *
 * <p>The body is read here, by a parser of its own, as a stream: a request is refused at its 10,001st view, or once
 * it passes 4 MiB (room for 10,000 views of the longest ids), while it is read, not after the whole of it has been
 * read into memory.
 */
@RestController
class ViewsController {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_.:-]{1,64}");
    private static final int MAX_VIEWS = 10_000;
    private static final long MAX_BYTES = 4L * 1024 * 1024;
    private static final Logger log = LoggerFactory.getLogger(ViewsController.class);

    /**
     * Reads request bodies only, with a size limit checked as each chunk of input arrives. Each view is read as its own
     * tree from the middle of the stream, so Jackson's trailing-token check is off; {@link #read} checks the end.
     */
    private static final JsonMapper BODIES = JsonMapper.builder(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxDocumentLength(MAX_BYTES).build())
            .build()).disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    private static final List<String> FIELDS_IN_ORDER = List.of("videoId", "viewerId", "viewedAt");
    private static final Set<String> FIELDS = Set.copyOf(FIELDS_IN_ORDER);

    private final ViewSender sender;
    private final InstantSource clock;
    private final IngestProperties properties;

    ViewsController(ViewSender sender, InstantSource clock, IngestProperties properties) {
        this.sender = sender;
        this.clock = clock;
        this.properties = properties;
    }

    @PostMapping(path = "/v1/views", consumes = "application/json")
    ResponseEntity<Map<String, Integer>> record(HttpServletRequest request,
                                                @RequestHeader(name = "Idempotency-Key", required = false)
                                                String idempotencyKey) throws IOException {
        if (idempotencyKey == null) {
            throw new BadView("Idempotency-Key header required (one per request, sent again with every resend)");
        }
        if (!ID.matcher(idempotencyKey).matches()) {
            throw new BadView("Idempotency-Key must be 1-64 of A-Z a-z 0-9 _ . : -");
        }
        var batch = read(request.getInputStream(), clock.instant());
        // The key counts once only with the views it was first sent with: another player using the same key, or a
        // key reused with other views, is a new request, not a resend to drop.
        var requestKey = idempotencyKey + ":" + batch.fingerprint();
        sender.send(batch.views(), requestKey);
        return ResponseEntity.accepted().body(Map.of("accepted", batch.views().size()));
    }

    /**
     * A request's views, and a fingerprint of them as sent (each view's videoId, viewerId and viewedAt, or nothing
     * where viewedAt was left out, before it defaults to "now"): a resend has the same one.
     */
    record Batch(List<ViewEvent> views, String fingerprint) {
    }

    /** One view (an object) or an array of them, refused at the first view over {@code MAX_VIEWS}. */
    private Batch read(InputStream body, Instant now) {
        var views = new ArrayList<ViewEvent>();
        var digest = sha256();
        try (var parser = BODIES.createParser(body)) {
            var first = parser.nextToken();
            if (first == JsonToken.START_OBJECT) {
                views.add(parse(fingerprinted(BODIES.readTree(parser), digest), now));
            } else if (first == JsonToken.START_ARRAY) {
                while (parser.nextToken() == JsonToken.START_OBJECT) {
                    if (views.size() == MAX_VIEWS) {
                        throw new BadView("at most " + MAX_VIEWS + " views per request");
                    }
                    views.add(parse(fingerprinted(BODIES.readTree(parser), digest), now));
                }
                if (parser.currentToken() != JsonToken.END_ARRAY) {
                    throw new BadView("an array of views must hold objects only");
                }
            } else {
                throw new BadView("expected a view or an array of views");
            }
            if (parser.nextToken() != null) {
                throw new BadView("nothing may follow the view or array of views");
            }
        } catch (StreamConstraintsException e) {
            throw new BadView("request body larger than " + MAX_BYTES / (1024 * 1024) + " MiB");
        }
        return new Batch(views, HexFormat.of().formatHex(digest.digest(), 0, 16));   // 128 bits
    }

    private static JsonNode fingerprinted(JsonNode node, MessageDigest digest) {
        for (var field : FIELDS_IN_ORDER) {
            var value = node.hasNonNull(field) ? node.get(field).asString() : "";
            digest.update(value.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
        }
        digest.update((byte) 1);
        return node;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private ViewEvent parse(JsonNode node, Instant now) {
        // A misspelt field (viewedAT) would otherwise be dropped, and the view counted at "now".
        for (var field : node.propertyNames()) {
            if (!FIELDS.contains(field)) {
                throw new BadView("unknown field " + field + " (expected videoId, viewerId, viewedAt)");
            }
        }
        var videoId = text(node, "videoId");
        var viewerId = text(node, "viewerId");
        var viewedAt = node.hasNonNull("viewedAt") ? Instant.parse(node.get("viewedAt").asString()) : now;
        if (viewedAt.isAfter(now.plus(properties.maxSkew()))) {
            throw new BadView("viewedAt " + viewedAt + " is in the future");
        }
        return new ViewEvent(videoId, viewerId, viewedAt, now);
    }

    private static String text(JsonNode node, String field) {
        var value = node.hasNonNull(field) ? node.get(field).asString() : "";
        if (!ID.matcher(value).matches()) {
            throw new BadView(field + " must be 1-64 of A-Z a-z 0-9 _ . : -");
        }
        return value;
    }

    static final class BadView extends RuntimeException {
        BadView(String message) {
            super(message);
        }
    }

    @ExceptionHandler({BadView.class, java.time.format.DateTimeParseException.class})
    ProblemDetail badRequest(RuntimeException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(JacksonException.class)
    ProblemDetail unreadable(JacksonException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "not valid JSON: " + e.getOriginalMessage());
    }

    /**
     * Not recorded (in time): the player sends the request again. A failed send can also throw synchronously
     * (KafkaException), not only through its future. The cause stays in the log: a player needs to know to send
     * again, not which broker failed.
     */
    @ExceptionHandler({ViewSender.NotRecorded.class, KafkaException.class})
    ProblemDetail kafkaUnavailable(Exception e) {
        log.warn("views not recorded (or not known to be)", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "views not recorded, or not known to be; send them again with the same Idempotency-Key");
    }
}
