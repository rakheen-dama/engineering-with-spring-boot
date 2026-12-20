package com.engineeringwithspringboot.showcase.strava.contracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The vectors against the rules in recording.md and live.md, written out once more from their text. Most were made with the
 * lesson's own code: this shows that the text says the same.
 */
class VectorsTest {

    private record Point(double lat, double lon, long at) {
    }

    private record State(String state, long at) {
    }

    @Test
    void figures() throws IOException {
        var cases = cases("figures");
        assertThat(cases).hasSizeGreaterThan(10);
        for (var v : cases) {
            var name = v.get("name").asString();
            var states = states(v.get("states"));
            long until = v.has("until") ? millis(v.get("until")) : states.getLast().at;
            double metres = 0;
            long moving = 0;
            for (int i = 0; i < states.size(); i++) {
                if (states.get(i).state.equals("STARTED")) {
                    long from = states.get(i).at;
                    long to = i + 1 < states.size() ? states.get(i + 1).at : until;
                    moving += to - from;
                    var part = points(v.get("points")).stream().filter(p -> p.at >= from && p.at <= to).toList();
                    for (int p = 1; p < part.size(); p++) {
                        metres += metres(part.get(p - 1), part.get(p));
                    }
                }
            }
            var expected = v.get("expected");
            assertThat(Math.round(metres)).as("metres: %s", name).isEqualTo(expected.get("distanceMeters").asLong());
            assertThat(moving / 1000).as("moving: %s", name).isEqualTo(expected.get("movingSeconds").asLong());
            assertThat((until - states.getFirst().at) / 1000).as("elapsed: %s", name).isEqualTo(expected.get("elapsedSeconds").asLong());
        }
    }

    @Test
    void outline() throws IOException {
        for (var v : cases("outline")) {
            int n = v.get("points").asInt();
            var picked = new ArrayList<Integer>();
            for (int i = 0; i < Math.min(n, 64); i++) {
                picked.add(n <= 64 ? i : (int) ((long) i * (n - 1) / 63));
            }
            assertThat(ints(v.get("picked"))).as("%d points", n).isEqualTo(picked).doesNotHaveDuplicates();
        }
    }

    @Test
    void saving() throws IOException {
        for (var v : cases("saving")) {
            var chunks = new TreeMap<Integer, Integer>();
            v.get("chunks").forEach(c -> chunks.putIfAbsent(c.get("first").asInt(), c.get("points").asInt()));
            int whole = 0;
            for (var chunk : chunks.entrySet()) {
                if (chunk.getKey() <= whole) {
                    whole = Math.max(whole, chunk.getKey() + chunk.getValue());
                }
            }
            Integer missing = whole < v.get("points").asInt() ? whole : null;
            assertThat(v.get("missingFrom").isNull() ? null : v.get("missingFrom").asInt()).as(v.get("name").asString()).isEqualTo(missing);
        }
    }

    @Test
    void answers() throws IOException {
        for (var v : read("saving").get("answers").get("cases")) {
            int status = v.get("status").asInt();
            var then = status / 100 == 2 ? "go-on" : status == 409 ? "send-from-missing"
                    : status == 0 || status == 401 || status == 408 || status == 429 || status >= 500
                    || v.get("code").isNull() ? "again" : "stop";       // without a code it isn't Fellmark that refuses
            assertThat(v.get("then").asString()).as("%d", status).isEqualTo(then);
        }
    }

    @Test
    void dates() throws IOException {
        for (var v : read("saving").get("dates").get("cases")) {
            long fromNow = v.get("fromNowMs").asLong();
            assertThat(fromNow <= 10 * 60_000 && fromNow >= -365L * 24 * 3_600_000).as("%d ms", fromNow)
                    .isEqualTo(v.get("accepted").asBoolean());
        }
    }

    @Test
    void refused() throws IOException {
        for (var v : read("saving").get("refused").get("cases")) {
            var refusedAt = !goodChunk(v.get("points")) ? "points" : !goodLog(v) ? "complete" : null;
            assertThat(v.get("refusedAt").isNull() ? null : v.get("refusedAt").asString()).as(v.get("name").asString()).isEqualTo(refusedAt);
        }
    }

    private static boolean goodChunk(JsonNode columns) {
        int n = columns.get("at").size();
        if (n == 0 || columns.get("lat").size() != n || columns.get("lon").size() != n) {
            return false;
        }
        var points = points(columns);
        for (int i = 0; i < n; i++) {
            if (Math.abs(points.get(i).lat) > 90 || Math.abs(points.get(i).lon) > 180 || i > 0 && points.get(i).at <= points.get(i - 1).at) {
                return false;
            }
        }
        return true;
    }

    private static boolean goodLog(JsonNode v) {
        var states = states(v.get("states"));
        for (int i = 0; i < states.size(); i++) {
            boolean last = i == states.size() - 1;
            if (i == 0 && !states.get(i).state.equals("STARTED") || last != states.get(i).state.equals("COMPLETE")
                    || i > 0 && states.get(i).at < states.get(i - 1).at) {
                return false;
            }
        }
        return points(v.get("points")).stream().allMatch(p -> p.at >= states.getFirst().at && p.at <= states.getLast().at);
    }

    /** The order of live points, with a list where the service has Redis. */
    @Test
    void live() throws IOException {
        for (var v : cases("live")) {
            var name = v.get("name").asString();
            String activity = null;
            String state = null;
            int metres = 0;
            int moving = 0;
            var arrived = new ArrayList<Integer>();        // by arrival; the numbers go on counting over all sessions
            var known = new HashSet<Integer>();
            int before = 0;
            int previous = 0;
            for (var step : v.get("steps")) {
                if (step.has("update")) {
                    var u = step.get("update");
                    var id = u.get("activityId").asString();
                    if (activity != null && id.compareTo(activity) < 0) {
                        continue;
                    }
                    if (!id.equals(activity)) {
                        before += arrived.size();
                        arrived.clear();
                        known.clear();
                        activity = id;
                        state = null;
                        metres = 0;
                        moving = 0;
                    }
                    ints(u.get("points").get("seq")).stream().filter(known::add).forEach(arrived::add);
                    state = "FINISHED".equals(state) ? state : u.get("state").asString();
                    if (u.get("distanceMeters").asInt() >= metres) {
                        metres = u.get("distanceMeters").asInt();
                        moving = u.get("movingSeconds").asInt();
                    }
                } else if (step.has("forget")) {
                    before += arrived.size();
                    arrived.clear();
                    known.clear();
                    activity = null;
                    metres = 0;
                } else if (activity == null) {
                    assertThat(step.get("answer").isNull()).as(name).isTrue();
                } else {
                    var answer = step.get("answer");
                    boolean goesOn = activity.equals(step.get("poll").get("activity").asString(null));
                    int since = goesOn && step.get("poll").get("since").asString().equals("previous") ? Math.max(0, previous - before) : 0;
                    assertThat(answer.get("activityId").asString()).as(name).isEqualTo(activity);
                    assertThat(answer.get("state").asString()).as(name).isEqualTo(state);
                    assertThat(answer.get("distanceMeters").asInt()).as(name).isEqualTo(metres);
                    assertThat(answer.get("movingSeconds").asInt()).as(name).isEqualTo(moving);
                    assertThat(ints(answer.get("seqs"))).as(name).isEqualTo(arrived.subList(since, arrived.size()));
                    previous = before + arrived.size();
                }
            }
        }
    }

    @Test
    void playback() throws IOException {
        long delay = read("playback").get("delayMs").asLong();
        for (var v : cases("playback")) {
            var points = new TreeMap<Long, Point>();
            for (var step : v.get("steps")) {
                if (step.has("received")) {
                    points(step.get("received")).forEach(p -> points.put(p.at, p));
                    continue;
                }
                long shown = step.get("at").asLong() - delay;
                var where = "%s at %d".formatted(v.get("name").asString(), step.get("at").asLong());
                var from = points.floorEntry(shown);
                if (from == null) {
                    assertThat(step.get("drawn").isNull()).as(where).isTrue();
                    continue;
                }
                var a = from.getValue();
                var b = points.higherEntry(shown) == null ? a : points.higherEntry(shown).getValue();
                double part = a == b ? 0 : (double) (shown - a.at) / (b.at - a.at);
                assertThat(step.get("drawn").get("lat").asDouble()).as(where).isCloseTo(a.lat + part * (b.lat - a.lat), within(1e-6));
                assertThat(step.get("drawn").get("lon").asDouble()).as(where).isCloseTo(a.lon + part * (b.lon - a.lon), within(1e-6));
            }
        }
        for (var v : read("playback").get("signal").get("cases")) {
            assertThat(v.get("noSignal").asBoolean()).isEqualTo(v.get("silentMs").asLong() > 10_000);
        }
    }

    private static double metres(Point a, Point b) {
        double dLat = Math.toRadians(b.lat - a.lat);
        double dLon = Math.toRadians(b.lon - a.lon);
        double h = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(a.lat)) * Math.cos(Math.toRadians(b.lat)) * Math.pow(Math.sin(dLon / 2), 2);
        return 2 * 6_371_008.8 * Math.asin(Math.sqrt(h));
    }

    private static List<Point> points(JsonNode columns) {
        var points = new ArrayList<Point>();
        for (int i = 0; i < columns.get("at").size(); i++) {
            points.add(new Point(columns.get("lat").get(i).asDouble(), columns.get("lon").get(i).asDouble(), columns.get("at").get(i).asLong()));
        }
        return points;
    }

    private static List<State> states(JsonNode states) {
        var all = new ArrayList<State>();
        states.forEach(s -> all.add(new State(s.get("state").asString(), millis(s.get("at")))));
        return all;
    }

    private static long millis(JsonNode at) {
        return Instant.parse(at.asString()).truncatedTo(ChronoUnit.MILLIS).toEpochMilli();
    }

    private static List<Integer> ints(JsonNode array) {
        var all = new ArrayList<Integer>();
        array.forEach(n -> all.add(n.asInt()));
        return all;
    }

    private static JsonNode cases(String file) throws IOException {
        return read(file).get("cases");
    }

    private static JsonNode read(String file) throws IOException {
        return JsonMapper.builder().build().readTree(ContractsTest.read("vectors/" + file + ".json"));
    }
}
