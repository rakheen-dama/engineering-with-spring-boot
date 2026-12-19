package com.engineeringwithspringboot.strava.activity.domain;

import com.engineeringwithspringboot.strava.activity.ActivityProperties;
import com.engineeringwithspringboot.strava.activity.shard.Shard;
import com.engineeringwithspringboot.strava.activity.shard.Shards;
import java.sql.Timestamp;
import java.time.InstantSource;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every night: forgets uploads that nobody went on with for {@code activity.abandon-after} (the phone was lost, or the app
 * deleted). Sweeping too early costs a phone time, not data: it still has its copy, and when it wants to complete the
 * activity it is told that everything from point 0 is missing, and starts again (episode 5).
 *
 * <p>That holds for the phone's own protocol. With the source's API the server has the only copy; 30 days without a point
 * is a recording that was never stopped.
 */
@Component
public class UploadSweep {

    private static final Logger log = LoggerFactory.getLogger(UploadSweep.class);

    private record Upload(String athleteId, UUID activityId) {
    }

    private final Shards shards;
    private final ActivityTable table;
    private final ActivityProperties properties;
    private final InstantSource clock;

    UploadSweep(Shards shards, ActivityTable table, ActivityProperties properties, InstantSource clock) {
        this.shards = shards;
        this.table = table;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(cron = "${activity.sweep-cron}")
    public void run() {
        var before = Timestamp.from(clock.instant().minus(properties.abandonAfter()));
        for (var shard : shards.all()) {
            var abandoned = shard.db().sql("""
                    SELECT athlete_id, activity_id FROM upload_chunks GROUP BY athlete_id, activity_id
                    HAVING max(received_at) < :before
                    UNION
                    SELECT athlete_id, id FROM activities a WHERE state = 'RECORDING' AND received_at < :before
                      AND NOT EXISTS (SELECT 1 FROM upload_chunks c
                                      WHERE c.athlete_id = a.athlete_id AND c.activity_id = a.id)""")
                    .param("before", before).query(Upload.class).list();
            abandoned.forEach(upload -> forget(shard, upload, before));
            if (!abandoned.isEmpty()) {
                log.info("{} abandoned uploads swept on shard {}", abandoned.size(), shard.index());
            }
        }
    }

    /** Under the same locks as a request for this activity, and only if none came in since the list was made. */
    private void forget(Shard shard, Upload upload, Timestamp before) {
        shard.inTransaction(() -> {
            table.lockId(shard.db(), upload.athleteId, upload.activityId);
            shard.db().sql("SELECT 1 FROM activities WHERE athlete_id = ? AND id = ? FOR UPDATE")
                    .params(upload.athleteId, upload.activityId).query(Integer.class).optional();
            boolean goesOn = shard.db().sql("""
                    SELECT EXISTS (SELECT 1 FROM upload_chunks
                                   WHERE athlete_id = ? AND activity_id = ? AND received_at >= ?)""")
                    .params(upload.athleteId, upload.activityId, before).query(Boolean.class).single();
            if (!goesOn) {
                UploadChunks.delete(shard.db(), upload.athleteId, upload.activityId);
                shard.db().sql("DELETE FROM activities WHERE athlete_id = ? AND id = ? AND state = 'RECORDING'")
                        .params(upload.athleteId, upload.activityId).update();
            }
            return null;
        });
    }
}
