package com.engineeringwithspringboot.showcase.strava.activity.archive;

import com.engineeringwithspringboot.showcase.strava.activity.ActivityProperties;
import com.engineeringwithspringboot.showcase.strava.activity.routes.RouteArchive;
import com.engineeringwithspringboot.showcase.strava.activity.routes.RouteTable;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shard;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shards;
import com.engineeringwithspringboot.showcase.strava.activity.support.DatabaseErrors;
import java.time.InstantSource;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Moves the routes of months older than {@code activity.hot-months} to object storage: copies each, reads the copy back, switches
 * the activity to it, and at the end drops the month with all of Postgres's copies. At every step the activity points at a
 * whole route, and every step can be repeated, so after a crash the next run starts over and skips what was switched. One
 * instance at a time per shard.
 */
@Component
class ArchiveJob {

    private static final Logger log = LoggerFactory.getLogger(ArchiveJob.class);
    private static final int BATCH = 100;

    private record Route(String athleteId, UUID activityId, LocalDate month) {
    }

    private final Shards shards;
    private final RouteArchive archive;
    private final ActivityProperties properties;
    private final InstantSource clock;

    ArchiveJob(Shards shards, RouteArchive archive, ActivityProperties properties, InstantSource clock) {
        this.shards = shards;
        this.archive = archive;
        this.properties = properties;
        this.clock = clock;
    }

    /** What fails is as it was, and is done by the next run. */
    @Scheduled(cron = "${activity.archive-cron}")
    void run() {
        for (var shard : shards.all()) {
            try {
                shard.alone("route-archive", () -> archive(shard));
            } catch (RouteArchive.Away e) {
                return;                                   // for all shards alike, and the log has one line about it
            } catch (RuntimeException e) {
                if (!DatabaseErrors.unavailable(e)) {
                    log.warn("{}: old routes not archived this time", shard, e);
                }
            }
        }
    }

    private void archive(Shard shard) {
        forgetDeleted(shard);
        var oldestHot = RouteTable.monthOf(clock.instant()).minusMonths(properties.hotMonths());
        for (var month : RouteTable.months(shard.db())) {
            if (month.isBefore(oldestHot)) {
                move(shard, month);
            }
        }
    }

    private void move(Shard shard, LocalDate month) {
        try {
            do {
                for (var batch = notSwitched(shard, month); !batch.isEmpty(); batch = notSwitched(shard, month)) {
                    batch.forEach(route -> copyAndSwitch(shard, route));
                }
            } while (!dropped(shard, month));
            log.info("{}: the routes of {} are archived", shard, month);
        } catch (RuntimeException e) {
            if (e instanceof RouteArchive.Away || DatabaseErrors.unavailable(e)) {
                throw e;
            }
            log.warn("{}: the routes of {} stay in Postgres until the next run", shard, month, e);      // the other months go on
        }
    }

    private static List<Route> notSwitched(Shard shard, LocalDate month) {
        return shard.db().sql("""
                SELECT r.athlete_id, r.activity_id, r.month FROM routes r
                JOIN activities a ON a.athlete_id = r.athlete_id AND a.id = r.activity_id
                WHERE r.month = ? AND NOT a.archived LIMIT ?""").params(month, BATCH).query(Route.class).list();
    }

    private void copyAndSwitch(Shard shard, Route route) {
        // Said before it is done: if this job dies now and the athlete deletes the activity, the copy is still found.
        if (!mark(shard, route, "copied")) {
            return;                                       // deleted by its athlete meanwhile, and its route with it
        }
        var data = RouteTable.read(shard.db(), route.month, route.athleteId, route.activityId);
        if (data.isEmpty()) {
            return;                                       // deleted just now
        }
        archive.put(route.month, route.athleteId, route.activityId, data.get());
        var copy = archive.get(route.month, route.athleteId, route.activityId);
        if (copy.filter(bytes -> Arrays.equals(bytes, data.get())).isEmpty()) {
            throw new IllegalStateException("the copy of a route differs: " + route.activityId);
        }
        if (!mark(shard, route, "archived")) {
            archive.delete(route.month, route.athleteId, route.activityId);                // deleted by its athlete meanwhile
        }
    }

    private static boolean mark(Shard shard, Route route, String column) {
        return shard.db().sql("UPDATE activities SET " + column + " = true WHERE athlete_id = ? AND id = ? AND state = 'COMPLETE'")
                .params(route.athleteId, route.activityId).update() == 1;
    }

    /**
     * Drops the partition, unless a route arrived in it meanwhile, from a phone that was in a drawer. The lock is on the whole
     * table, as DROP needs it, and first: whoever reads locks the table, then the partition, and so must we. Everybody else
     * waits behind it, so it isn't waited for long.
     */
    private static boolean dropped(Shard shard, LocalDate month) {
        return shard.inTransaction(() -> {
            shard.db().sql("SET LOCAL lock_timeout = '1s'").update();
            shard.db().sql("LOCK TABLE routes IN ACCESS EXCLUSIVE MODE").update();
            if (!notSwitched(shard, month).isEmpty()) {
                return false;
            }
            RouteTable.drop(shard.db(), month);
            return true;
        });
    }

    /**
     * Deleted activities that may still have a copy: storage was away when they were deleted, or a job died between copying and
     * switching. Nobody is copying now, so here a row can be said to have none.
     */
    private void forgetDeleted(Shard shard) {
        List<Route> left;
        do {
            left = shard.db().sql("""
                    SELECT athlete_id, id AS activity_id, (date_trunc('month', started_at AT TIME ZONE 'UTC'))::date AS month
                    FROM activities WHERE state = 'DELETED' AND copied LIMIT ?""").param(BATCH).query(Route.class).list();
            for (var route : left) {
                archive.delete(route.month, route.athleteId, route.activityId);
                shard.db().sql("UPDATE activities SET copied = false WHERE athlete_id = ? AND id = ?")
                        .params(route.athleteId, route.activityId).update();
            }
        } while (left.size() == BATCH);
    }
}
