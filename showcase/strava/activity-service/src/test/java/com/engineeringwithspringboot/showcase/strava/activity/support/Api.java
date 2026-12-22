package com.engineeringwithspringboot.showcase.strava.activity.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** activity-service as the gateway calls it for somebody. */
public final class Api {

    public static final String GATEWAY = "test-token-gateway-to-activity";
    public static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    public record Reply(int status, HttpHeaders headers, JsonNode body) {

        public Reply ok() {
            assertThat(status).as("%s", body).isBetween(200, 299);
            return this;
        }

        public void isProblem(int status, String code) {
            assertThat(this.status).as("%s", body).isEqualTo(status);
            assertThat(code()).isEqualTo(code);
            assertThat(headers.firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
            if (status == 503) {
                assertThat(headers.firstValue("Retry-After")).contains("1");
            }
        }

        /** A 400 about this field. */
        public void isInvalid(String field) {
            isProblem(400, "invalid-request");
            assertThat(body.required("detail").asString()).isEqualTo("Something in the request is not right.");
            assertThat(body.required("errors").valueStream().map(e -> e.required("field").asString())).contains(field);
        }

        public String code() {
            return body == null ? null : body.path("code").asString(null);
        }

        public String text(String field) {
            return body.path(field).isNull() ? null : body.path(field).asString();
        }

        public long number(String field) {
            return body.required(field).asLong();
        }

        public String fact(String key) {
            return body.required("facts").valueStream().filter(f -> f.required("key").asString().equals(key))
                    .map(f -> f.required("text").asString()).findFirst().orElse(null);
        }

        public List<String> ids() {
            return body.required("items").valueStream().map(item -> item.required("activityId").asString()).toList();
        }
    }

    private final String base;

    public Api(int port) {
        this.base = "http://127.0.0.1:" + port;
    }

    public Reply get(String athlete, String path) {
        return send("GET", athlete, path, null);
    }

    public Reply put(String athlete, String path, String body) {
        return send("PUT", athlete, path, body);
    }

    public Reply patch(String athlete, String path, String body) {
        return send("PATCH", athlete, path, body);
    }

    public Reply delete(String athlete, String path) {
        return send("DELETE", athlete, path, null);
    }

    public void introduce(String athlete, String country) {
        put(athlete, "/api/athletes/" + athlete, "{\"name\":\"" + athlete + "\",\"country\":\"" + country + "\"}").ok();
    }

    public void friends(String one, String other) {
        put(one, "/api/friends/" + other, null).ok();
        assertThat(put(other, "/api/friends/" + one, null).ok().text("status")).isEqualTo("friends");
    }

    public static String path(String athlete, UUID activity) {
        return "/api/athletes/" + athlete + "/activities/" + activity;
    }

    public Reply points(String athlete, Recording recording, int first, int count) {
        return put(athlete, path(athlete, recording.id()) + "/points/" + first, recording.points(first, count));
    }

    public Reply complete(String athlete, Recording recording) {
        return put(athlete, path(athlete, recording.id()), recording.complete());
    }

    /** Points in chunks of 1,000, then "that was all of it". */
    public Reply save(String athlete, Recording recording) {
        for (int first = 0; first < recording.size(); first += 1_000) {
            points(athlete, recording, first, Math.min(1_000, recording.size() - first)).ok();
        }
        return complete(athlete, recording).ok();
    }

    public Reply activity(String viewer, String athlete, UUID activity) {
        return get(viewer, path(athlete, activity));
    }

    public Reply route(String viewer, String athlete, UUID activity) {
        return get(viewer, path(athlete, activity) + "/route");
    }

    /** The whole answer is read, and only its status kept: a hundred long routes at once don't fit into the test. */
    public int statusOfRoute(String athlete, UUID activity) {
        var request = HttpRequest.newBuilder(URI.create(base + path(athlete, activity) + "/route")).timeout(Duration.ofSeconds(60))
                .header("X-Caller-Token", GATEWAY).header("X-Athlete-Id", athlete).build();
        try {
            return HTTP.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    public Reply send(String method, String athlete, String path, String body, String... headers) {
        return publish(method, athlete, path, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body), headers);
    }

    public Reply publish(String method, String athlete, String path, HttpRequest.BodyPublisher body, String... headers) {
        var request = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(60))
                .header("X-Caller-Token", GATEWAY).method(method, body);
        if (athlete != null) {
            request.header("X-Athlete-Id", athlete);
        }
        if (body.contentLength() != 0 && !List.of(headers).contains("Content-Type")) {
            request.header("Content-Type", "application/json");
        }
        if (headers.length > 0) {
            request.headers(headers);
        }
        try {
            var response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return new Reply(response.statusCode(), response.headers(),
                    response.body().isEmpty() ? null : JSON.readTree(response.body()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
