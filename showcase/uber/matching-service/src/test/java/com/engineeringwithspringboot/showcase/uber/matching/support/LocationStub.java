package com.engineeringwithspringboot.showcase.uber.matching.support;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Drivers on a line, metres apart from their area's middle; areas are a degree of latitude each. */
public final class LocationStub extends Stub {

    private record Driver(int area, int metres) {
    }

    private final Map<String, Driver> free = new ConcurrentHashMap<>();
    private volatile boolean unavailable;

    LocationStub() {
        super(World.TOKEN_LOCATION);
    }

    public void put(String driver, int area, int metres) {
        free.put(driver, new Driver(area, metres));
    }

    public void remove(String driver) {
        free.remove(driver);
    }

    /** One of its Redis servers is away: it can't say. */
    public void unavailable(boolean yes) {
        unavailable = yes;
    }

    /** The region that {@link #answer} says for an area. */
    static String region(int area) {
        return "85%06xfffffff".formatted(area);
    }

    public long searches(int area) {
        return searchTimes(area).size();
    }

    /** When somebody looked for drivers there. */
    public List<Instant> searchTimes(int area) {
        return calls().stream().filter(call -> call.query().contains("lat=" + (double) area + "&")).map(Call::at).toList();
    }

    @Override
    Reply answer(Call call) {
        if (unavailable) {
            return Reply.problem(503, "positions-unavailable");
        }
        var asked = Stream.of(call.query().split("&")).map(p -> p.split("=")).collect(Collectors.toMap(p -> p[0], p -> p[1]));
        int area = (int) Double.parseDouble(asked.get("lat"));
        int radius = Integer.parseInt(asked.get("radiusMetres"));
        var drivers = free.entrySet().stream().filter(d -> d.getValue().area() == area && d.getValue().metres() <= radius)
                .sorted(Comparator.comparingInt((Map.Entry<String, Driver> d) -> d.getValue().metres()).thenComparing(Map.Entry::getKey))
                .limit(Integer.parseInt(asked.get("limit")))
                .map(d -> Map.of("driverId", d.getKey(), "metres", d.getValue().metres() + 0.2)).toList();
        return new Reply(200, Map.of("region", region(area), "shard", 1, "regionsAsked", 1, "drivers", List.copyOf(drivers), "addedLater", 1));
    }
}
