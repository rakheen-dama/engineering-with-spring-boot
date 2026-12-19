package com.engineeringwithspringboot.strava.systemtests.support;

import com.engineeringwithspringboot.strava.phone.recording.GpsPoint;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpMethod;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/** The system as athletes and their friends see it: through the gateway. */
public final class Api {

    public record Response(int status, JsonNode body) {

        public JsonNode ok() {
            if (status / 100 != 2) {
                throw new AssertionError("answered " + status + ": " + body);
            }
            return body;
        }
    }

    /** An activity's page. */
    public record Detail(UUID activityId, String type, int distanceMeters, int movingSeconds, int elapsedSeconds,
                         List<GpsPoint> route) {
    }

    public record FeedPage(List<FeedEntry> activities, String next) {
    }

    public record FeedEntry(UUID activityId, String athleteId, Instant endedAt, int distanceMeters) {
    }

    /** What a poll of a friend's live activity answered. */
    public record Live(String activityId, String state, int distanceMeters, List<GpsPoint> points, long next) {
    }

    public record Entry(String athleteId, long metres) {
    }

    private final RestClient http;

    public Api(URI gateway) {
        this.http = RestClient.builder().baseUrl(gateway.toString()).requestFactory(Http.timeouts())
                .bufferContent((uri, method) -> true).build();          // as the gateway: see its ProxyClient
    }

    public Response call(HttpMethod method, String as, String path, Object body) {
        var request = http.method(method).uri(path).header("X-Athlete-Id", as);
        if (body != null) {
            request.body(body);
        }
        return request.exchange((q, response) -> {
            var bytes = response.getBody().readAllBytes();
            return new Response(response.getStatusCode().value(),
                    bytes.length == 0 ? null : tools.jackson.databind.json.JsonMapper.shared().readTree(bytes));
        });
    }

    public void athlete(String id, String country) {
        call(HttpMethod.PUT, id, "/v1/athletes/" + id, Map.of("country", country)).ok();
    }

    /** Each accepts the other. */
    public void friends(String a, String b) {
        call(HttpMethod.PUT, a, "/v1/friendships/" + a + "/" + b, null).ok();
        call(HttpMethod.PUT, b, "/v1/friendships/" + b + "/" + a, null).ok();
    }

    /** Saves an activity as a phone does after a sync without trouble: one request of points, one to complete. */
    public UUID save(String athlete, String type, List<GpsPoint> route, Instant end) {
        var id = com.engineeringwithspringboot.strava.activity.domain.ActivityIds.at(route.getFirst().at());
        var activity = "/v1/athletes/" + athlete + "/activities/" + id;
        call(HttpMethod.PUT, athlete, activity + "/points/0", route).ok();
        call(HttpMethod.PUT, athlete, activity, Map.of("type", type, "points", route.size(), "states", List.of(
                Map.of("state", "STARTED", "at", route.getFirst().at()),
                Map.of("state", "COMPLETE", "at", end)))).ok();
        return id;
    }

    public void changeType(String athlete, UUID activity, String type) {
        call(HttpMethod.PATCH, athlete, "/v1/athletes/" + athlete + "/activities/" + activity, Map.of("type", type)).ok();
    }

    public void delete(String athlete, UUID activity) {
        call(HttpMethod.DELETE, athlete, "/v1/athletes/" + athlete + "/activities/" + activity, null).ok();
    }

    public Response open(String viewer, String athlete, UUID activity) {
        return call(HttpMethod.GET, viewer, "/v1/athletes/" + athlete + "/activities/" + activity, null);
    }

    public Detail detail(String viewer, String athlete, UUID activity) {
        var body = open(viewer, athlete, activity).ok();
        return new Detail(UUID.fromString(body.get("activityId").asString()), body.get("type").asString(),
                body.get("distanceMeters").asInt(), body.get("movingSeconds").asInt(),
                body.get("elapsedSeconds").asInt(), points(body.get("route")));
    }

    public FeedPage feed(String viewer, String mode, String cursor, int size) {
        var body = call(HttpMethod.GET, viewer, "/v1/feed?mode=" + mode + "&size=" + size
                + (cursor == null ? "" : "&cursor=" + cursor), null).ok();
        var entries = body.get("activities").valueStream().map(a -> new FeedEntry(
                UUID.fromString(a.get("activityId").asString()), a.get("athleteId").asString(),
                Instant.parse(a.get("endedAt").asString()), a.get("distanceMeters").asInt())).toList();
        return new FeedPage(entries, body.get("next").isNull() ? null : body.get("next").asString());
    }

    /** Every activity of a feed, page by page. */
    public List<FeedEntry> wholeFeed(String viewer, String mode) {
        var all = new ArrayList<FeedEntry>();
        String cursor = null;
        do {
            var page = feed(viewer, mode, cursor, 50);
            all.addAll(page.activities());
            cursor = page.next();
        } while (cursor != null);
        return all;
    }

    /** A poll, with the cursor of the last one (null at first). Null if the athlete isn't live (or not a friend). */
    public Live live(String viewer, String athlete, Live last) {
        var response = call(HttpMethod.GET, viewer, "/v1/athletes/" + athlete + "/live"
                + (last == null ? "" : "?activity=" + last.activityId() + "&since=" + last.next()), null);
        if (response.status() == 404) {
            return null;
        }
        var body = response.ok();
        return new Live(body.get("activityId").asString(), body.get("state").asString(),
                body.get("distanceMeters").asInt(), points(body.get("points")), body.get("next").asLong());
    }

    public List<Entry> top(String type, String region, String window, int k) {
        var body = call(HttpMethod.GET, "anyone", "/v1/leaderboards/" + type + "?region=" + region + "&window=" + window
                + "&k=" + k, null).ok();
        return body.get("entries").valueStream()
                .map(e -> new Entry(e.get("athleteId").asString(), e.get("metres").asLong())).toList();
    }

    private static List<GpsPoint> points(JsonNode array) {
        return array.valueStream().map(p -> new GpsPoint(p.get("lat").asDouble(), p.get("lon").asDouble(),
                Instant.parse(p.get("at").asString()))).toList();
    }
}
