package com.engineeringwithspringboot.strava.activity.archive;

import com.engineeringwithspringboot.strava.activity.route.Partitions;
import com.engineeringwithspringboot.strava.activity.shard.Shard;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

/**
 * Episode 7b's fix: copy a route, check the copy, then switch the activity's row to it; Postgres's copies leave
 * together, at the end, with their partition. At every step the row points at a whole route. Each step can be
 * repeated, so after a crash the next run starts over and skips what was switched.
 */
public class CopyThenSwitchMover implements RouteMover {

    private static final int BATCH = 100;

    private final ArchiveStorage storage;
    private final List<ArchiveHook> hooks;

    public CopyThenSwitchMover(ArchiveStorage storage, List<ArchiveHook> hooks) {
        this.storage = storage;
        this.hooks = hooks;
    }

    @Override
    public void move(Shard shard, LocalDate month) {
        do {
            for (var batch = notSwitched(shard, month); !batch.isEmpty(); batch = notSwitched(shard, month)) {
                batch.forEach(route -> copyAndSwitch(shard, month, route));
            }
        } while (!dropped(shard, month));
    }

    private static List<Route> notSwitched(Shard shard, LocalDate month) {
        return shard.db().sql("""
                SELECT r.athlete_id, r.activity_id, r.data
                FROM routes r JOIN activities a ON a.athlete_id = r.athlete_id AND a.id = r.activity_id
                WHERE r.month = ? AND NOT a.archived LIMIT %d""".formatted(BATCH)).param(month)
                .query(Route.class).list();
    }

    private void copyAndSwitch(Shard shard, LocalDate month, Route route) {
        // Said before it is done: if this job dies now and the athlete deletes the activity, the copy is still found.
        int announced = shard.db().sql("""
                UPDATE activities SET copied = true WHERE athlete_id = ? AND id = ? AND state = 'COMPLETE'""")
                .params(route.athleteId(), route.activityId()).update();
        if (announced == 0) {
            return;                                           // deleted by its athlete meanwhile, and its route with it
        }
        storage.put(month, route.athleteId(), route.activityId(), route.data());
        hooks.forEach(h -> h.reached("copied"));
        if (!Arrays.equals(storage.get(month, route.athleteId(), route.activityId()), route.data())) {
            throw new IllegalStateException("the copy of route " + route.activityId() + " differs");
        }
        int switched = shard.db().sql("""
                UPDATE activities SET archived = true WHERE athlete_id = ? AND id = ? AND state = 'COMPLETE'""")
                .params(route.athleteId(), route.activityId()).update();
        if (switched == 0) {
            storage.delete(month, route.athleteId(), route.activityId());        // deleted by its athlete meanwhile
        }
        hooks.forEach(h -> h.reached("switched"));
    }

    /**
     * Drops the partition, unless a route arrived in it meanwhile (a phone that was offline for months). The lock is on
     * the whole table, as DROP needs it, and first: a reader locks table, then partition, and so must we.
     */
    private boolean dropped(Shard shard, LocalDate month) {
        boolean dropped = shard.inTransaction(() -> {
            shard.db().sql("SET LOCAL lock_timeout = '2s'").update();
            shard.db().sql("LOCK TABLE routes IN ACCESS EXCLUSIVE MODE").update();
            if (!notSwitched(shard, month).isEmpty()) {
                return false;
            }
            shard.db().sql("DROP TABLE IF EXISTS " + Partitions.name(month)).update();
            return true;
        });
        hooks.forEach(h -> h.reached("dropped"));
        return dropped;
    }
}
