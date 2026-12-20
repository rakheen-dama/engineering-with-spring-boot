package com.engineeringwithspringboot.showcase.strava.activity.activities;

import com.engineeringwithspringboot.showcase.strava.activity.ActivityProperties;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shard;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shards;
import com.engineeringwithspringboot.showcase.strava.activity.support.DatabaseErrors;
import java.sql.Timestamp;
import java.time.InstantSource;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every night: forgets uploads that nobody went on with for {@code activity.abandon-after}. Sweeping too early costs a phone
 * time, not data: it has its copy, is told that everything from point 0 on is missing, and starts again.
 */
@Component
class UploadSweep {

    private static final Logger log = LoggerFactory.getLogger(UploadSweep.class);
    private static final int BATCH = 500;

    private record Upload(String athleteId, UUID activityId) {
    }

    private final Shards shards;
    private final ActivityProperties properties;
    private final InstantSource clock;

    UploadSweep(Shards shards, ActivityProperties properties, InstantSource clock) {
        this.shards = shards;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(cron = "${activity.sweep-cron}")
    void run() {
        var before = Timestamp.from(clock.instant().minus(properties.abandonAfter()));
        for (var shard : shards.all()) {
            try {
                int swept = 0;
                List<Upload> abandoned;
                do {
                    abandoned = abandoned(shard, before);
                    abandoned.forEach(upload -> forget(shard, upload, before));
                    swept += abandoned.size();
                } while (abandoned.size() == BATCH);
                if (swept > 0) {
                    log.info("{}: {} uploads forgotten that nobody went on with", shard, swept);
                }
            } catch (RuntimeException e) {
                if (!DatabaseErrors.unavailable(e)) {
                    log.warn("{}: abandoned uploads not swept this time", shard, e);
                }
            }
        }
    }

    private static List<Upload> abandoned(Shard shard, Timestamp before) {
        return shard.db().sql("""
                SELECT athlete_id, activity_id FROM upload_chunks GROUP BY athlete_id, activity_id
                HAVING max(received_at) < ? LIMIT ?""").params(before, BATCH).query(Upload.class).list();
    }

    /** Under the activity's lock, and only if nothing came in since the list was made. */
    private static void forget(Shard shard, Upload upload, Timestamp before) {
        shard.inTransaction(() -> {
            Saving.lock(shard, upload.athleteId, upload.activityId);
            return shard.db().sql("""
                    DELETE FROM upload_chunks WHERE athlete_id = :athlete AND activity_id = :activity AND NOT EXISTS (
                        SELECT FROM upload_chunks WHERE athlete_id = :athlete AND activity_id = :activity AND received_at >= :before)""")
                    .param("athlete", upload.athleteId).param("activity", upload.activityId).param("before", before).update();
        });
    }
}
