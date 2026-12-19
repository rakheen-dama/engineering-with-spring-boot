package com.engineeringwithspringboot.strava.activity.archive;

import com.engineeringwithspringboot.strava.activity.route.Partitions;
import com.engineeringwithspringboot.strava.activity.shard.Shard;
import java.time.LocalDate;
import java.util.List;

/**
 * Episode 7b's ❌ option: take a batch out of Postgres, then put it in object storage. Between the two, the only copy
 * is in this process's memory.
 */
public class DeleteFirstMover implements RouteMover {

    private static final int BATCH = 100;

    private final ArchiveStorage storage;
    private final List<ArchiveHook> hooks;

    public DeleteFirstMover(ArchiveStorage storage, List<ArchiveHook> hooks) {
        this.storage = storage;
        this.hooks = hooks;
    }

    @Override
    public void move(Shard shard, LocalDate month) {
        var db = shard.db();
        while (true) {
            var batch = db.sql("""
                    DELETE FROM routes WHERE month = ? AND (athlete_id, activity_id) IN
                        (SELECT athlete_id, activity_id FROM routes WHERE month = ? LIMIT %d)
                    RETURNING athlete_id, activity_id, data""".formatted(BATCH)).params(month, month)
                    .query(Route.class).list();
            if (batch.isEmpty()) {
                db.sql("DROP TABLE " + Partitions.name(month)).update();
                return;
            }
            hooks.forEach(h -> h.reached("deleted"));
            for (var route : batch) {
                storage.put(month, route.athleteId(), route.activityId(), route.data());
                hooks.forEach(h -> h.reached("copied"));
                db.sql("UPDATE activities SET archived = true, copied = true WHERE athlete_id = ? AND id = ?")
                        .params(route.athleteId(), route.activityId()).update();
                hooks.forEach(h -> h.reached("switched"));
            }
        }
    }
}
