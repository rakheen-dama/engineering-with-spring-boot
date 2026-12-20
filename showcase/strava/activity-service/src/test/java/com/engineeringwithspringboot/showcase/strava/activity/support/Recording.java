package com.engineeringwithspringboot.showcase.strava.activity.support;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import tools.jackson.databind.JsonNode;

/** What a phone recorded: a wandering course with a point at a steady interval, from the start to the last point. */
public record Recording(UUID id, String type, Instant start, double[] lat, double[] lon, long[] at) {

    public static Recording run(int seed, int points, Instant start) {
        return of(seed, points, start, Duration.ofSeconds(5), "RUN", 20);
    }

    /** Points that can't be packed well: each is somewhere else, at an uneven time. */
    public static Recording wild(int seed, int points, Instant start) {
        return of(seed, points, start, Duration.ofMillis(60), "RIDE", 1_000_000);
    }

    private static Recording of(int seed, int points, Instant start, Duration every, String type, int step) {
        var random = new Random(seed);
        var first = start.toEpochMilli();
        var lat = new double[points];
        var lon = new double[points];
        var at = new long[points];
        long y = 54_600_000;
        long x = -3_130_000;
        for (int i = 0; i < points; i++) {
            lat[i] = y / 1e6;
            lon[i] = x / 1e6;
            at[i] = first + i * every.toMillis() + (step > 1_000 ? random.nextInt(50) : 0);
            y = Math.clamp(y + random.nextInt(-step, step), -90_000_000, 90_000_000);
            x = Math.clamp(x + random.nextInt(-step, step), -180_000_000, 180_000_000);
        }
        if (points > 0) {
            at[0] = first;
        }
        return new Recording(id(start), type, start, lat, lon, at);
    }

    /** A UUIDv7 that begins with this moment. */
    public static UUID id(Instant start) {
        var random = UUID.randomUUID();
        return new UUID(start.toEpochMilli() << 16 | 0x7000 | random.getMostSignificantBits() & 0xFFF, random.getLeastSignificantBits());
    }

    public Recording withId(UUID id) {
        return new Recording(id, type, start, lat, lon, at);
    }

    public int size() {
        return at.length;
    }

    public Instant end() {
        return size() == 0 ? start.plusSeconds(60) : Instant.ofEpochMilli(at[size() - 1]);
    }

    public String points(int first, int count) {
        int end = first + count;
        return "{\"lat\":" + Arrays.toString(Arrays.copyOfRange(lat, first, end)) + ",\"lon\":"
                + Arrays.toString(Arrays.copyOfRange(lon, first, end)) + ",\"at\":" + Arrays.toString(Arrays.copyOfRange(at, first, end)) + "}";
    }

    public String complete() {
        return complete(type, size(), states(start, "STARTED", end(), "COMPLETE"));
    }

    public static String complete(String type, int points, String states) {
        return "{\"type\":\"" + type + "\",\"states\":" + states + ",\"points\":" + points + "}";
    }

    /** {@code at, state, at, state, ...} */
    public static String states(Object... changes) {
        return IntStream.range(0, changes.length / 2)
                .mapToObj(i -> "{\"state\":\"" + changes[2 * i + 1] + "\",\"at\":\"" + changes[2 * i] + "\"}")
                .collect(Collectors.joining(",", "[", "]"));
    }

    /** Whether an answer's {@code points} are these. */
    public boolean is(JsonNode points) {
        return Arrays.equals(lat, numbers(points, "lat")) && Arrays.equals(lon, numbers(points, "lon"))
                && Arrays.equals(at, points.required("at").valueStream().mapToLong(JsonNode::asLong).toArray());
    }

    private static double[] numbers(JsonNode points, String column) {
        return points.required(column).valueStream().mapToDouble(JsonNode::asDouble).toArray();
    }

    public static List<String> keys(String athlete, Recording... recordings) {
        return Arrays.stream(recordings).map(r -> r.start().toString().substring(0, 7) + "/" + athlete + "/" + r.id()).toList();
    }
}
