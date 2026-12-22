package com.engineeringwithspringboot.showcase.strava.companions.live;

import com.engineeringwithspringboot.showcase.strava.companions.recording.Point;
import com.engineeringwithspringboot.showcase.strava.companions.recording.Recording;
import com.engineeringwithspringboot.showcase.strava.companions.recording.StateChange.State;
import com.engineeringwithspringboot.showcase.strava.companions.recording.Type;
import com.engineeringwithspringboot.showcase.strava.companions.saving.Fellmark;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * Tells friends where the athlete is (contracts/live.md, "What a phone sends"): at once when something happened, and every 5 s
 * when nothing did. One update at a time, each with every point since the last that arrived, so what was lost on the way comes
 * with the next one. Best effort: the recording never waits for it.
 */
public final class LiveSender {

    /** The most one update may carry. */
    private static final int MOST_POINTS = 100;

    /** How long a session lasts without an update. */
    private static final Duration SESSION = Duration.ofHours(1);

    enum LiveState { RECORDING, PAUSED, FINISHED }

    record Points(int[] seq, double[] lat, double[] lon, long[] at) {
    }

    record Update(UUID activityId, Type type, LiveState state, int distanceMeters, int movingSeconds, Points points) {
    }

    private final Fellmark fellmark;
    private final Recording recording;
    private final long every;
    private final Object sending = new Object();  // one update at a time
    private boolean news = true;                  // the start
    private boolean closed;
    private int arrived;                          // so many points have
    private boolean endIsKnown;

    public LiveSender(Fellmark fellmark, Recording recording, Duration every) {
        this.fellmark = fellmark;
        this.recording = recording;
        this.every = every.toNanos();
    }

    public LiveSender start() {
        Thread.ofPlatform().daemon().name("live-" + recording.athleteId()).start(this::untilTheEnd);
        return this;
    }

    /** A new point or a button. */
    public synchronized void changed() {
        news = true;
        notifyAll();
    }

    /** The app is being closed. */
    public synchronized void close() {
        closed = true;
        notifyAll();
    }

    /** If the update that said so was lost, friends would look for a signal until the session expires. After that nobody does. */
    public void makeSureTheEndIsKnown() {
        if (recording.lastEntry().isAfter(Instant.now().minus(SESSION))) {
            send();
        }
    }

    private void untilTheEnd() {
        long sent = System.nanoTime();
        while (waitForNews(sent)) {
            sent = System.nanoTime();
            if (send() == LiveState.FINISHED) {
                return;
            }
        }
    }

    private synchronized boolean waitForNews(long sent) {
        try {
            while (!news && !closed) {
                long left = (sent + every - System.nanoTime()) / 1_000_000;
                if (left <= 0) {
                    break;
                }
                wait(left);
            }
        } catch (InterruptedException e) {
            return false;
        }
        news = false;
        return !closed;
    }

    private LiveState send() {
        synchronized (sending) {
            if (endIsKnown) {
                return LiveState.FINISHED;
            }
            var state = switch (recording.state()) {          // before the points: a FINISHED update has all of them
                case STARTED -> LiveState.RECORDING;
                case PAUSED -> LiveState.PAUSED;
                case COMPLETE -> LiveState.FINISHED;
            };
            int size = recording.size();
            int first = Math.max(arrived, size - MOST_POINTS);
            var update = new Update(recording.id(), recording.type(), state, recording.distanceMeters(),
                    recording.movingSeconds(Instant.now()), columns(first, recording.points(first, size)));
            if (fellmark.share(recording.athleteId(), update)) {
                arrived = size;
                endIsKnown = state == LiveState.FINISHED;
            }
            return state;
        }
    }

    private static Points columns(int first, List<Point> points) {
        return new Points(IntStream.range(first, first + points.size()).toArray(), points.stream().mapToDouble(Point::lat).toArray(),
                points.stream().mapToDouble(Point::lon).toArray(), points.stream().mapToLong(Point::at).toArray());
    }
}
