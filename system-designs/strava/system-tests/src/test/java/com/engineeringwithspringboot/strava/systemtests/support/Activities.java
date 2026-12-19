package com.engineeringwithspringboot.strava.systemtests.support;

import com.engineeringwithspringboot.strava.phone.Course;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** Many small activities, and what any leaderboard over them should say: added up here, in the test. */
public final class Activities {

    private record Saved(UUID id, String athlete, String country, String type, LocalDate day, int metres) {
    }

    private final Api api;
    private final List<Saved> saved = new ArrayList<>();

    public Activities(Api api) {
        this.api = api;
    }

    /** {@code n} runs by athletes {@code prefix-0 ..}, ending over the {@code days} days up to {@code last}. */
    public void runs(String prefix, int n, int athletes, int days, Instant last) {
        for (int a = 0; a < athletes; a++) {
            api.athlete(prefix + a, a % 2 == 0 ? "ZA" : "KE");
        }
        for (int i = 0; i < n; i++) {
            var at = last.minus(Duration.ofDays(i % days)).minusSeconds(60L + i);
            save(prefix + i % athletes, i % athletes % 2 == 0 ? "ZA" : "KE", "RUN", 2 + i % 7, at);
        }
    }

    public UUID save(String athlete, String country, String type, int points, Instant start) {
        var route = Course.run(saved.size()).points(points, Duration.ofSeconds(5), start);
        var id = api.save(athlete, type, route, route.getLast().at());
        saved.add(new Saved(id, athlete, country, type,
                LocalDate.ofInstant(route.getLast().at(), ZoneOffset.UTC), SystemTest.metres(route)));
        return id;
    }

    /** The board over the {@code days} days up to {@code last} (null: all time). Ties as Redis breaks them. */
    public List<Api.Entry> top(String type, String region, LocalDate last, int days, int k) {
        return saved.stream()
                .filter(s -> s.type.equals(type) && (region.equals("world") || s.country.equals(region)))
                .filter(s -> last == null || !s.day.isAfter(last) && s.day.isAfter(last.minusDays(days)))
                .collect(Collectors.groupingBy(Saved::athlete, Collectors.summingLong(Saved::metres)))
                .entrySet().stream().filter(e -> e.getValue() > 0).map(e -> new Api.Entry(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingLong(Api.Entry::metres).thenComparing(Api.Entry::athleteId).reversed())
                .limit(k).toList();
    }
}
