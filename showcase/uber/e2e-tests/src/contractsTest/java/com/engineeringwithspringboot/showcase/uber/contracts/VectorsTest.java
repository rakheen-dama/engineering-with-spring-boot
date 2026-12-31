package com.engineeringwithspringboot.showcase.uber.contracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The vectors against the rules in rides.md, matching.md, redis.md and phone.md, written out once more from their text. Those
 * made with the lesson's own code show that the text says the same.
 */
class VectorsTest {

    private static final double EARTH_RADIUS = 6_372_797.560856;

    private record Place(double lat, double lng) {

        double metresTo(Place other) {
            double dLat = Math.toRadians(other.lat - lat);
            double dLng = Math.toRadians(other.lng - lng);
            double h = Math.pow(Math.sin(dLat / 2), 2)
                    + Math.cos(Math.toRadians(lat)) * Math.cos(Math.toRadians(other.lat)) * Math.pow(Math.sin(dLng / 2), 2);
            return 2 * EARTH_RADIUS * Math.asin(Math.sqrt(h));
        }

        Place east(double metres) {
            return new Place(lat, lng + Math.toDegrees(metres / EARTH_RADIUS / Math.cos(Math.toRadians(lat))));
        }
    }

    // ── phone.md, "Pings" ──

    @Test
    void pings() throws IOException {
        var cases = read("pings").get("cases");
        assertThat(cases).hasSizeGreaterThan(9);
        for (var v : cases) {
            var name = v.get("name").asString();
            var steps = new ArrayList<Double>(List.of(0.0));
            v.get("legs").forEach(leg -> {
                for (int i = 0; i < leg.get("seconds").asInt(); i++) {
                    steps.add(leg.get("metresPerSecond").asDouble());
                }
            });
            var here = new Place(-26.2041, 28.0473);
            Place taken = null;
            int takenAt = 0;
            Integer refusedAt = null;
            var sentAt = new ArrayList<Integer>();
            double worst = 0;
            int silence = 0;
            for (int second = 0; second < steps.size(); second++) {
                here = here.east(steps.get(second));
                boolean due = refusedAt != null ? second >= refusedAt + 2
                        : taken == null || taken.metresTo(here) + steps.get(second) > 100 || second - takenAt >= 20;
                if (due) {
                    sentAt.add(second);
                    if (notHeard(v, second)) {
                        refusedAt = second;
                    } else {
                        refusedAt = null;
                        taken = here;
                        takenAt = second;
                    }
                }
                if (taken != null) {
                    worst = Math.max(worst, taken.metresTo(here));
                    silence = Math.max(silence, second - takenAt);
                }
            }
            assertThat(sentAt).as(name).hasSize(v.get("pings").asInt());
            if (v.has("sentAt")) {
                assertThat(sentAt).as(name).isEqualTo(ints(v.get("sentAt")));
            }
            assertThat(Math.round(worst)).as("metres off: %s", name).isEqualTo(v.get("worstMetres").asLong());
            assertThat(silence).as("silence: %s", name).isEqualTo(v.get("longestSilence").asInt()).isLessThan(30);
        }
    }

    private static boolean notHeard(JsonNode v, int second) {
        for (var gap : v.get("notHeard")) {
            if (second >= gap.get("from").asInt() && second <= gap.get("to").asInt()) {
                return true;
            }
        }
        return false;
    }

    // ── rides.md ──

    @Test
    void prices() throws IOException {
        var vectors = read("prices");
        var pickup = place(vectors.get("pickup"));
        for (var v : vectors.get("cases")) {
            double road = pickup.metresTo(place(v.get("destination"))) * 1.3;
            int metres = (int) road;
            int seconds = (int) (road / 8.3);
            assertThat(metres).isEqualTo(v.get("metres").asInt());
            assertThat(seconds).isEqualTo(v.get("seconds").asInt());
            assertThat(200 + metres * 90L / 1000 + seconds * 20L / 60).isEqualTo(v.get("cents").asLong());
        }
    }

    /** "Every step", from the table itself: from, to and again of each row. */
    @Test
    void everyStepOfARide() throws IOException {
        var table = new HashMap<String, List<String>>();
        Pattern.compile("^\\| (cancel, `while: MATCHING`|cancel, `while: MATCHED`|pickup|complete) \\| ([^|]+) \\| `([A-Z_]+)` \\| `([A-Z_]+)` \\| `([A-Z_]+)` \\| 409 `ride-changed` \\|$",
                Pattern.MULTILINE).matcher(ContractsTest.read("rides.md")).results()
                .forEach(m -> table.put(m.group(1).replace("`", ""), List.of(m.group(2), m.group(3), m.group(4), m.group(5))));
        assertThat(table).hasSize(4);
        var rows = Map.of("rider cancels the search", "cancel, while: MATCHING", "rider cancels the match", "cancel, while: MATCHED",
                "driver cancels the match", "cancel, while: MATCHED", "driver picks up", "pickup", "driver completes", "complete");
        var steps = read("rides").get("steps");
        assertThat(steps).hasSize(5 * 6);
        for (var v : steps) {
            var step = v.get("step").asString();
            var row = table.get(rows.get(step));
            var status = v.get("status").asString();
            boolean nobodysRide = step.startsWith("driver") && Set.of("MATCHING", "NO_DRIVERS").contains(status);   // no driver yet, or ever
            boolean moves = status.equals(row.get(1));
            boolean again = status.equals(row.get(3));
            int answer = nobodysRide ? 404 : moves || again ? 200 : 409;
            assertThat(v.get("answer").asInt()).as("%s in %s", step, status).isEqualTo(answer);
            assertThat(v.get("after").asString()).as("%s in %s", step, status).isEqualTo(answer == 200 ? row.get(2) : status);
            assertThat(row.get(0)).as(step).contains(step.startsWith("driver") ? "driver" : "rider");
        }
        for (var v : read("rides").get("overdue")) {
            var status = v.get("status").asString();
            assertThat(v.get("after").asString()).isEqualTo(status.equals("MATCHING") ? "NO_DRIVERS" : status);
        }
    }

    @Test
    void requesting() throws IOException {
        for (var v : read("rides").get("requests")) {
            var fare = v.get("fare").asString();
            var code = fare.startsWith("somebody") ? "not-found" : fare.startsWith("has its ride") ? null
                    : fare.equals("has run out") ? "fare-expired"
                    : Set.of("MATCHING", "MATCHED", "PICKED_UP").contains(text(v.get("otherRide"), "none")) ? "ride-active" : null;
            assertThat(text(v.get("code"), null)).as(v.toString()).isEqualTo(code);
            assertThat(v.get("answer").asInt()).as(v.toString())
                    .isEqualTo(code == null ? fare.startsWith("has its ride") ? 200 : 201 : code.equals("not-found") ? 404 : 409);
        }
    }

    @Test
    void answeringAnOffer() throws IOException {
        for (var v : read("rides").get("answers")) {
            var outcome = text(v.get("outcome"), null);
            var status = v.get("status").asString();
            String code = null;
            var outcomeAfter = outcome;
            var statusAfter = status;
            if (v.get("answer").asString().equals("DECLINE")) {
                outcomeAfter = outcome == null ? "DECLINED" : outcome;
            } else if (!"ACCEPTED".equals(outcome)) {
                code = !status.equals("MATCHING") ? "ride-closed" : outcome != null || v.get("endsInMs").asLong() <= 0 ? "offer-over"
                        : v.get("onAnotherRide").asBoolean() ? "driver-busy" : null;
                if (code == null) {
                    outcomeAfter = "ACCEPTED";
                    statusAfter = "MATCHED";
                }
            }
            assertThat(text(v.get("code"), null)).as(v.toString()).isEqualTo(code);
            assertThat(v.get("http").asInt()).as(v.toString()).isEqualTo(code == null ? 200 : 409);
            assertThat(text(v.get("outcomeAfter"), null)).as(v.toString()).isEqualTo(outcomeAfter);
            assertThat(v.get("statusAfter").asString()).as(v.toString()).isEqualTo(statusAfter);
        }
    }

    @Test
    void makingAnOffer() throws IOException {
        for (var v : read("rides").get("offers")) {
            var name = v.get("name").asString();
            long left = v.get("leftMs").asLong();
            var driver = v.get("driver");
            boolean free = driver.get("car").asBoolean() && !driver.get("onRide").asBoolean()
                    && (driver.get("offerUntilMs").isNull() || driver.get("offerUntilMs").asLong() + 120_000 <= 0);
            var code = !v.get("status").asString().equals("MATCHING") ? "ride-closed" : v.get("anotherOfferOpen").asBoolean() ? "offer-open"
                    : left < 5_000 ? "too-late" : !free ? "driver-busy" : null;
            assertThat(text(v.get("code"), null)).as(name).isEqualTo(code);
            assertThat(v.get("answer").asInt()).as(name).isEqualTo(code == null ? 200 : 409);
            assertThat(v.get("windowMs").isNull() ? null : v.get("windowMs").asLong()).as(name).isEqualTo(code == null ? Math.min(10_000, left) : null);
        }
    }

    // ── redis.md ──

    /** The shards by the rule in the text. Which region a place is in needs H3: location-service's own test. */
    @Test
    void shards() throws Exception {
        var vectors = read("regions");
        assertThat(vectors.get("places")).hasSizeGreaterThan(12);
        for (var place : vectors.get("places")) {
            var name = place.get("name").asString();
            assertThat(shard(place.get("region").asString())).as(name).isEqualTo(place.get("shard").asInt());
            for (var asked : List.of(place.get("asked3km"), place.get("asked10km"))) {
                assertThat(asked.get(0).get("region")).as("%s: its own region first", name).isEqualTo(place.get("region"));
                var regions = new HashSet<String>();
                asked.forEach(a -> {
                    assertThat(a.get("region").asString()).matches("85[0-9a-f]{6}fffffff");
                    assertThat(regions.add(a.get("region").asString())).isTrue();
                });
                for (var a : asked) {
                    assertThat(shard(a.get("region").asString())).as(name).isEqualTo(a.get("shard").asInt());
                }
            }
        }
        var homes = new TreeMap<String, Integer>();
        for (var driver : vectors.get("drivers")) {
            homes.put(driver.get("driverId").asString(), driver.get("shard").asInt());
            assertThat(shard(driver.get("driverId").asString())).isEqualTo(driver.get("shard").asInt());
        }
        var people = Pattern.compile("^\\| `([a-z]+)` \\| [A-Z][a-z]+ \\| driver \\| [^|]+ \\| KRB \\d{3} \\| ([0-2]) \\|$", Pattern.MULTILINE)
                .matcher(ContractsTest.read("README.md")).results().toList();
        assertThat(people).hasSize(3).allSatisfy(p -> assertThat(homes).containsEntry(p.group(1), Integer.valueOf(p.group(2))));
    }

    /** The journeys' areas are further apart than a search and its drivers can reach. */
    @Test
    void theJourneysDontMeet() throws IOException {
        var areas = new ArrayList<Place>();
        read("regions").get("places").forEach(p -> {
            if (p.get("name").asString().matches("J\\d|the city's centre")) {
                areas.add(place(p));
            }
        });
        assertThat(areas).hasSize(9);
        for (int i = 0; i < areas.size(); i++) {
            for (int j = 0; j < i; j++) {
                assertThat(areas.get(i).metresTo(areas.get(j))).isGreaterThan(39_000);
            }
        }
    }

    /** One driver's scripts in the order they reach Redis, with the promises of the table "Scripts". */
    @Test
    void positions() throws IOException {
        var cases = read("positions").get("cases");
        assertThat(cases).hasSizeGreaterThan(15);
        for (var v : cases) {
            var name = v.get("name").asString();
            var known = new HashMap<String, Object>();
            var seen = new TreeMap<String, Long>();                     // by region
            var gone = new HashMap<String, String>();                   // by region: the marks are on its shard
            for (var s : v.get("scripts")) {
                var region = text(s.get("region"), null);
                var session = text(s.get("session"), null);
                switch (s.get("run").asString()) {
                    case "ping" -> {
                        long seq = s.get("seq").asLong();
                        boolean old = session.equals(known.get("ended"))
                                || session.equals(known.get("session")) && seq <= (long) known.get("seq");
                        if (!old) {
                            known.putAll(Map.of("session", session, "seq", seq, "region", region, "at", s.get("at").asLong()));
                        }
                    }
                    case "index" -> {
                        long at = s.get("at").asLong();
                        if (!session.equals(gone.get(region)) && seen.getOrDefault(region, 0L) <= at) {
                            seen.put(region, at);
                        }
                    }
                    case "remove" -> {
                        if (s.get("before").isNull() || seen.getOrDefault(region, Long.MAX_VALUE) < s.get("before").asLong()) {
                            seen.remove(region);
                        }
                    }
                    case "busy" -> {
                        long version = s.get("version").asLong();
                        if (version >= (long) known.getOrDefault("version", 0L)) {
                            known.putAll(Map.of("busy", s.get("busy").asInt(), "version", version));
                        }
                    }
                    case "off" -> {
                        known.put("ended", session);
                        if (known.get("session") == null || session.equals(known.get("session"))) {
                            known.remove("region");
                            known.remove("at");
                        }
                    }
                    case "gone" -> {
                        seen.remove(region);
                        gone.put(region, session);
                    }
                    default -> throw new AssertionError(s);
                }
            }
            var expected = new TreeMap<String, Long>();
            v.get("found").properties().forEach(e -> expected.put(e.getKey(), e.getValue().asLong()));
            assertThat(seen).as(name).isEqualTo(expected);
        }
    }

    // ── matching.md, "A batch" ──

    /** Against every possible choice: as many riders as possible, then the fewest metres. */
    @Test
    void pairing() throws IOException {
        for (var v : read("pairing").get("cases")) {
            var name = v.get("name").asString();
            var riders = new ArrayList<Map<String, Integer>>();
            v.get("riders").forEach(rider -> {
                var drivers = new HashMap<String, Integer>();
                rider.forEach(d -> drivers.put(d.get("driverId").asString(), d.get("metres").asInt()));
                riders.add(drivers);
            });
            var chosen = new ArrayList<String>();
            v.get("chosen").forEach(d -> chosen.add(text(d, null)));
            assertThat(chosen).as(name).hasSameSizeAs(riders);
            int matched = 0;
            double metres = 0;
            var used = new HashSet<String>();
            for (int i = 0; i < riders.size(); i++) {
                if (chosen.get(i) != null) {
                    assertThat(used.add(chosen.get(i))).as("%s: nobody is chosen twice", name).isTrue();
                    matched++;
                    metres += riders.get(i).get(chosen.get(i));
                }
            }
            assertThat(matched).as(name).isEqualTo(v.get("matched").asInt());
            assertThat(metres).as(name).isEqualTo(v.get("metres").asDouble());
            assertThat((riders.size() - matched) * 1e6 + metres).as(name).isCloseTo(best(riders, 0, new HashSet<>()), within(1e-6));
        }
    }

    private static double best(List<Map<String, Integer>> riders, int from, Set<String> taken) {
        if (from == riders.size()) {
            return 0;
        }
        double best = 1e6 + best(riders, from + 1, taken);
        for (var driver : riders.get(from).entrySet()) {
            if (taken.add(driver.getKey())) {
                best = Math.min(best, driver.getValue() + best(riders, from + 1, taken));
                taken.remove(driver.getKey());
            }
        }
        return best;
    }

    private static int shard(String key) throws Exception {
        var digest = MessageDigest.getInstance("MD5").digest(key.getBytes(StandardCharsets.UTF_8));
        return (int) Long.remainderUnsigned(ByteBuffer.wrap(digest).getLong(), 3);
    }

    private static Place place(JsonNode node) {
        return new Place(node.get("lat").asDouble(), node.get("lng").asDouble());
    }

    private static String text(JsonNode node, String otherwise) {
        return node == null || node.isNull() ? otherwise : node.asString();
    }

    private static List<Integer> ints(JsonNode list) {
        var ints = new ArrayList<Integer>();
        list.forEach(i -> ints.add(i.asInt()));
        return ints;
    }

    private static JsonNode read(String vectors) throws IOException {
        return JsonMapper.builder().build().readTree(ContractsTest.read("vectors/" + vectors + ".json"));
    }
}
