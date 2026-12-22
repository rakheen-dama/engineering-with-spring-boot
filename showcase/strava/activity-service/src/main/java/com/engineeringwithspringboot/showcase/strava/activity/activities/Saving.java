package com.engineeringwithspringboot.showcase.strava.activity.activities;

import com.engineeringwithspringboot.showcase.strava.activity.activities.StateChange.State;
import com.engineeringwithspringboot.showcase.strava.activity.people.Athlete;
import com.engineeringwithspringboot.showcase.strava.activity.routes.Points;
import com.engineeringwithspringboot.showcase.strava.activity.routes.RouteCodec;
import com.engineeringwithspringboot.showcase.strava.activity.routes.RouteTable;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shard;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shards;
import com.engineeringwithspringboot.showcase.strava.activity.support.InvalidInput;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

/**
 * Takes a recording over from the phone (contracts/recording.md, "Saving"): its points at their positions, then "that was all
 * of it". The phone names everything, so every request may be repeated, in any order. Whatever is done to one activity, here,
 * in {@link Activities} and in {@link UploadSweep}, is done under its lock ({@link #lock}): it has no row to lock before it is
 * complete.
 */
@Component
class Saving {

    static final int LONGEST = 50_000;
    private static final int TRIES = 3;

    /** @param bytes of the packed route; null if it was saved before */
    record Saved(Activity activity, Integer bytes) {
    }

    private final Shards shards;
    private final ActivityTable table;
    private final Announcements announcements;
    private final PhoneTimes times;
    private final InstantSource clock;

    Saving(Shards shards, ActivityTable table, Announcements announcements, PhoneTimes times, InstantSource clock) {
        this.shards = shards;
        this.table = table;
        this.announcements = announcements;
        this.times = times;
        this.clock = clock;
    }

    static void lock(Shard shard, String athleteId, UUID id) {
        shard.lock("activity|" + athleteId + "|" + id);
    }

    void putPoints(Athlete me, String activityId, int first, Points points) {
        var shard = shards.of(me.athleteId());
        UUID id;
        try {
            id = times.checkId(activityId);
            checkChunk(first, points);
        } catch (InvalidInput e) {
            if (savedBefore(shard, me, activityId)) {
                return;                                   // it is a year old by now, say, and the phone never heard of it
            }
            throw e;
        }
        var data = RouteCodec.encode(points);
        shard.inTransaction(() -> {
            lock(shard, me.athleteId(), id);
            if (table.find(shard.db(), me.athleteId(), id).isEmpty()) {
                UploadChunks.put(shard.db(), me.athleteId(), id, first, points.size(), data, clock.instant());
            }
            return null;
        });
    }

    private boolean savedBefore(Shard shard, Athlete me, String activityId) {
        var id = PhoneTimes.readId(activityId);
        return id != null && table.find(shard.db(), me.athleteId(), id).isPresent();
    }

    private void checkChunk(int first, Points points) {
        if (points.size() == 0) {
            throw new InvalidInput("points", "must have at least one");
        }
        if (first + points.size() > LONGEST) {
            throw new InvalidInput("points", "must end before position " + LONGEST);
        }
        checkOrder(points);
        times.check("points.at[0]", Instant.ofEpochMilli(points.at()[0]));
        int last = points.size() - 1;
        times.check("points.at[" + last + "]", Instant.ofEpochMilli(points.at()[last]));
    }

    private static void checkOrder(Points points) {
        for (int i = 1; i < points.size(); i++) {
            if (points.at()[i] <= points.at()[i - 1]) {
                throw new InvalidInput("points.at[" + i + "]", "must be later than the one before");
            }
        }
    }

    /** Figures, outline, route, state and event: one transaction on the athlete's shard. */
    Saved complete(Athlete me, String activityId, ActivityType type, List<StateChange> states, int count) {
        var shard = shards.of(me.athleteId());
        var known = PhoneTimes.readId(activityId);
        if (known != null) {
            var before = table.find(shard.db(), me.athleteId(), known);
            if (before.isPresent()) {
                return new Saved(before.get(), null);     // whatever the request says
            }
        }
        var id = times.checkId(activityId);
        checkStates(states);
        var month = RouteTable.monthOf(states.getFirst().at());
        for (int attempt = 1; ; attempt++) {
            RouteTable.prepare(shard, month);
            try {
                return shard.inTransaction(() -> save(shard, me, id, type, states, count));
            } catch (DataIntegrityViolationException e) {
                if (attempt == TRIES || !RouteTable.partitionIsGone(e)) {
                    throw e;
                }
            }
        }
    }

    private void checkStates(List<StateChange> states) {
        int last = states.size() - 1;
        for (int i = 0; i <= last; i++) {
            var change = states.get(i);
            var field = "states[" + i + "]";
            if (i == 0 && change.state() != State.STARTED) {
                throw new InvalidInput(field + ".state", "must be STARTED, as the first");
            }
            if (i == last && change.state() != State.COMPLETE) {
                throw new InvalidInput(field + ".state", "must be COMPLETE, as the last");
            }
            if (i < last && change.state() == State.COMPLETE) {
                throw new InvalidInput(field + ".state", "must be the last one if it is COMPLETE");
            }
            if (i > 0 && change.at().isBefore(states.get(i - 1).at())) {
                throw new InvalidInput(field + ".at", "must not be earlier than the one before");
            }
            times.check(field + ".at", change.at());
        }
    }

    private Saved save(Shard shard, Athlete me, UUID id, ActivityType type, List<StateChange> states, int count) {
        var db = shard.db();
        lock(shard, me.athleteId(), id);
        var before = table.find(db, me.athleteId(), id);
        if (before.isPresent()) {
            return new Saved(before.get(), null);
        }
        var points = UploadChunks.assemble(db, me.athleteId(), id, count);
        checkOrder(points);
        checkWithin(points, states);
        var activity = new Activity(me.athleteId(), id, type, Activity.State.COMPLETE, states, states.getFirst().at(),
                states.getLast().at(), Figures.of(points, states), count, me.country(), Outline.of(points), false, 1);
        var route = RouteCodec.encode(points);
        table.insert(db, activity);
        RouteTable.write(db, activity.month(), me.athleteId(), id, route);
        UploadChunks.delete(db, me.athleteId(), id);
        announcements.changed(shard, activity);
        return new Saved(activity, route.length);
    }

    private static void checkWithin(Points points, List<StateChange> states) {
        int last = points.size() - 1;
        if (last >= 0 && points.at()[0] < states.getFirst().at().toEpochMilli()) {
            throw new InvalidInput("points.at[0]", "must not be before the first state change");
        }
        if (last >= 0 && points.at()[last] > states.getLast().at().toEpochMilli()) {
            throw new InvalidInput("points.at[" + last + "]", "must not be after the last state change");
        }
    }
}
