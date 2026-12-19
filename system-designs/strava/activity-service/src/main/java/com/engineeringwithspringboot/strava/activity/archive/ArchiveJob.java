package com.engineeringwithspringboot.strava.activity.archive;

import com.engineeringwithspringboot.strava.activity.ActivityProperties;
import com.engineeringwithspringboot.strava.activity.route.Partitions;
import com.engineeringwithspringboot.strava.activity.shard.Shard;
import com.engineeringwithspringboot.strava.activity.shard.Shards;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every night: the routes of months older than {@code activity.hot-months} go to object storage (episode 7b). */
@Component
public class ArchiveJob {

    private static final Logger log = LoggerFactory.getLogger(ArchiveJob.class);

    private final Shards shards;
    private final RouteMover mover;
    private final ArchiveStorage storage;
    private final ActivityProperties properties;
    private final InstantSource clock;

    ArchiveJob(Shards shards, RouteMover mover, ArchiveStorage storage, ActivityProperties properties,
               InstantSource clock) {
        this.shards = shards;
        this.mover = mover;
        this.storage = storage;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(cron = "${activity.archive-cron}")
    void nightly() {
        if (properties.routes() == ActivityProperties.Routes.PACKED) {
            run();
        }
    }

    /**
     * A month that fails (its lock wasn't free in time, storage didn't answer) is left as it is for the next night;
     * the other months and shards go on. The first failure is thrown at the end.
     */
    public void run() {
        storage.ensureBucket();
        var oldestHot = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC).withDayOfMonth(1)
                .minusMonths(properties.hotMonths());
        RuntimeException failure = null;
        for (var shard : shards.all()) {
            for (var month : Partitions.months(shard.db())) {
                if (month.isBefore(oldestHot)) {
                    try {
                        mover.move(shard, month);
                        log.info("routes of {} on shard {} archived", month, shard.index());
                    } catch (RuntimeException e) {
                        log.warn("routes of {} on shard {} not archived: {}", month, shard.index(), e.toString());
                        failure = failure == null ? e : failure;
                    }
                }
            }
            forgetDeleted(shard);
        }
        if (failure != null) {
            throw failure;
        }
    }

    /**
     * Deleted activities that may still have a copy: object storage was away when they were deleted, or the job died
     * between copying and switching. Only here, after the moves, is a row said to have none.
     */
    private void forgetDeleted(Shard shard) {
        shard.db().sql("SELECT athlete_id, id, started_at FROM activities WHERE state = 'DELETED' AND copied")
                .query((rs, n) -> new Leftover(rs.getString(1), rs.getObject(2, UUID.class),
                        LocalDate.ofInstant(rs.getTimestamp(3).toInstant(), ZoneOffset.UTC).withDayOfMonth(1)))
                .list().forEach(route -> {
                    storage.delete(route.month, route.athleteId, route.activityId);
                    shard.db().sql("UPDATE activities SET copied = false WHERE athlete_id = ? AND id = ?")
                            .params(route.athleteId, route.activityId).update();
                });
    }

    private record Leftover(String athleteId, UUID activityId, LocalDate month) {
    }
}
