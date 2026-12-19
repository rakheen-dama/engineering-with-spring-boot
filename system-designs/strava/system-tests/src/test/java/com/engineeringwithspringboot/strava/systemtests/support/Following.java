package com.engineeringwithspringboot.strava.systemtests.support;

import com.engineeringwithspringboot.strava.activity.domain.ActivityIds;
import com.engineeringwithspringboot.strava.phone.Course;
import com.engineeringwithspringboot.strava.phone.recording.GpsPoint;
import com.engineeringwithspringboot.strava.phone.viewer.Playback;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Random;
import org.springframework.http.HttpMethod;

/**
 * A friend's screen, in simulated time: a runner's points reach live-service with some jitter, the friend polls it,
 * and the screen asks {@link Playback} ten times a second where to draw the runner. The requests are real; only the
 * times are simulated.
 */
public final class Following {

    private static final double METRES_PER_SECOND = 3;
    private static final Duration FRAME = Duration.ofMillis(100);

    /** What the friend saw: the longest the runner stood still, and the furthest they moved between two frames. */
    public record Seen(Duration longestFreeze, double longestJumpMetres, double steadyStepMetres) {
    }

    private Following() {
    }

    /**
     * @param interval  between two GPS points
     * @param jitter    a point arrives up to this much after it was recorded
     * @param pollEvery between two polls; the first comes {@code pollAfter} after the first point
     */
    public static Seen watch(Api api, Playback screen, String athlete, Instant start, Duration length,
                             Duration interval, Duration jitter, Duration pollEvery, Duration pollAfter) {
        record Event(Instant at, int order, Runnable action) {
        }
        var run = new Course(-33.918861, 18.4233, METRES_PER_SECOND, 0, 1).points((int) length.dividedBy(interval) + 1, interval, start);
        var id = ActivityIds.at(start);
        var random = new Random(1);
        var events = new PriorityQueue<Event>(java.util.Comparator.comparing(Event::at).thenComparing(Event::order));
        for (int i = 0; i < run.size(); i++) {
            var point = run.get(i);
            int seq = i;
            events.add(new Event(point.at().plusMillis(jitter.isZero() ? 0 : random.nextLong(jitter.toMillis() + 1)), 0,
                    () -> api.call(HttpMethod.POST, athlete, "/v1/athletes/" + athlete + "/live", Map.of(
                            "activityId", id, "type", "RUN", "state", "RECORDING", "distanceMeters", seq,
                            "movingSeconds", seq, "points", List.of(Map.of("seq", seq, "lat", point.lat(),
                                    "lon", point.lon(), "at", point.at())))).ok()));
        }
        var end = start.plus(length);
        var last = new Api.Live[1];
        for (var t = start.plus(pollAfter); t.isBefore(end); t = t.plus(pollEvery)) {
            events.add(new Event(t, 1, () -> {
                var live = api.live(athlete, athlete, last[0]);
                if (live != null) {
                    last[0] = live;
                    screen.received(live.points().stream()
                            .map(p -> new Playback.Point(p.lat(), p.lon(), p.at())).toList());
                }
            }));
        }
        var frames = new ArrayList<Optional<Playback.Point>>();
        for (var t = start.plusSeconds(60); t.isBefore(end); t = t.plus(FRAME)) {     // after a minute of warming up
            while (!events.isEmpty() && !events.peek().at().isAfter(t)) {
                events.poll().action().run();
            }
            frames.add(screen.at(t));
        }
        return seen(frames, METRES_PER_SECOND * FRAME.toMillis() / 1000.0);
    }

    private static Seen seen(List<Optional<Playback.Point>> frames, double step) {
        int still = 0;
        int longest = 0;
        double jump = 0;
        for (int i = 1; i < frames.size(); i++) {
            double moved = metres(frames.get(i - 1), frames.get(i));
            still = moved < 0.01 ? still + 1 : 0;
            longest = Math.max(longest, still);
            jump = Math.max(jump, moved);
        }
        return new Seen(FRAME.multipliedBy(longest), jump, step);
    }

    private static double metres(Optional<Playback.Point> a, Optional<Playback.Point> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        return new GpsPoint(a.get().lat(), a.get().lon(), a.get().at())
                .metresTo(new GpsPoint(b.get().lat(), b.get().lon(), b.get().at()));
    }
}
