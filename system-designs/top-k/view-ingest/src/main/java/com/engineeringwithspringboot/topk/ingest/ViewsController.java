package com.engineeringwithspringboot.topk.ingest;

import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /v1/views}: one view, or an array of them (players batch their beacons). 202 once Kafka has every view
 * of the request ({@code acks=all}); 503 if it can't take them in time, so the player sends them again.
 */
@RestController
class ViewsController {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_.:-]{1,64}");
    private static final int MAX_VIEWS = 10_000;

    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final InstantSource clock;
    private final IngestProperties properties;

    ViewsController(KafkaTemplate<String, String> kafka, JsonMapper json, InstantSource clock,
                    IngestProperties properties) {
        this.kafka = kafka;
        this.json = json;
        this.clock = clock;
        this.properties = properties;
    }

    @PostMapping("/v1/views")
    ResponseEntity<Map<String, Integer>> record(@RequestBody JsonNode body) throws Exception {
        var now = clock.instant();
        var views = new ArrayList<ViewEvent>();
        for (var node : body.isArray() ? body : List.of(body)) {
            views.add(parse(node, now));
        }
        if (views.size() > MAX_VIEWS) {
            throw new BadView("at most " + MAX_VIEWS + " views per request");
        }
        var sends = views.stream()
                .map(v -> kafka.send(properties.topic(), properties.key().of(v), json.writeValueAsString(v)))
                .toArray(CompletableFuture[]::new);
        CompletableFuture.allOf(sends).get(properties.sendTimeout().toMillis(), TimeUnit.MILLISECONDS);
        return ResponseEntity.accepted().body(Map.of("accepted", views.size()));
    }

    private ViewEvent parse(JsonNode node, Instant now) {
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

    @ExceptionHandler({java.util.concurrent.TimeoutException.class, java.util.concurrent.ExecutionException.class})
    ProblemDetail kafkaUnavailable(Exception e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "views not recorded: " + e);
    }
}
