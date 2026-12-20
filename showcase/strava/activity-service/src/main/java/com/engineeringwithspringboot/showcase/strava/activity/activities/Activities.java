package com.engineeringwithspringboot.showcase.strava.activity.activities;

import com.engineeringwithspringboot.showcase.strava.activity.people.Athlete;
import com.engineeringwithspringboot.showcase.strava.activity.people.Friendships;
import com.engineeringwithspringboot.showcase.strava.activity.routes.PackedRoute;
import com.engineeringwithspringboot.showcase.strava.activity.routes.RouteArchive;
import com.engineeringwithspringboot.showcase.strava.activity.routes.RouteTable;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shards;
import com.engineeringwithspringboot.showcase.strava.activity.support.Fact;
import com.engineeringwithspringboot.showcase.strava.activity.support.NotFound;
import com.engineeringwithspringboot.showcase.strava.activity.support.Refused;
import com.engineeringwithspringboot.showcase.strava.activity.support.Refused.Code;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Saved activities: looked at by their athlete and friends, corrected and deleted by their athlete. */
@Component
class Activities {

    private static final Duration PATIENCE_WHEN_DELETING = Duration.ofSeconds(1);

    record Route(PackedRoute points, Fact fact) {
    }

    private final Shards shards;
    private final ActivityTable table;
    private final Friendships friendships;
    private final RouteArchive archive;
    private final Announcements announcements;

    Activities(Shards shards, ActivityTable table, Friendships friendships, RouteArchive archive, Announcements announcements) {
        this.shards = shards;
        this.table = table;
        this.friendships = friendships;
        this.archive = archive;
        this.announcements = announcements;
    }

    /** Not found if there is none, if it was deleted, or if it isn't the caller's to see. */
    Activity visible(Athlete me, String athleteId, String activityId) {
        if (!friendships.maySee(me, athleteId)) {
            throw new NotFound();
        }
        return there(athleteId, id(activityId));
    }

    private Activity there(String athleteId, UUID id) {
        return table.find(shards.of(athleteId).db(), athleteId, id).filter(activity -> !activity.isDeleted())
                .orElseThrow(NotFound::new);
    }

    private static UUID id(String activityId) {
        var id = PhoneTimes.readId(activityId);
        if (id == null) {
            throw new NotFound();
        }
        return id;
    }

    Route route(Athlete me, String athleteId, String activityId) {
        var activity = visible(me, athleteId, activityId);
        return stored(activity).or(() -> stored(there(athleteId, activity.id())))        // archived or deleted between two reads
                .orElseThrow(() -> new IllegalStateException("the route of an activity is in neither place: " + activity.id()));
    }

    private Optional<Route> stored(Activity activity) {
        if (!activity.archived()) {
            return RouteTable.read(shards.of(activity.athleteId()).db(), activity.month(), activity.athleteId(), activity.id())
                    .map(data -> new Route(new PackedRoute(data), new Fact("route-from-postgres",
                            "route: " + Fact.size(data.length) + " in Postgres")));
        }
        try {
            return archive.get(activity.month(), activity.athleteId(), activity.id())
                    .map(data -> new Route(new PackedRoute(data), new Fact("route-from-archive",
                            "route: " + Fact.size(data.length) + " from the archive")));
        } catch (RouteArchive.Away e) {
            throw new Refused(Code.STORAGE_UNAVAILABLE, e);
        }
    }

    /** A run saved as a ride by mistake. The same type again changes nothing. */
    Activity correct(Athlete me, String activityId, ActivityType type) {
        var id = id(activityId);
        var shard = shards.of(me.athleteId());
        return shard.inTransaction(() -> {
            Saving.lock(shard, me.athleteId(), id);
            var activity = there(me.athleteId(), id);
            if (activity.type() == type) {
                return activity;
            }
            var corrected = activity.changed(type, Activity.State.COMPLETE);
            table.update(shard.db(), corrected);
            announcements.changed(shard, corrected);
            return corrected;
        });
    }

    /** For good, and at once for everybody. Object storage is only asked for a moment: what it keeps, ArchiveJob deletes. */
    void delete(Athlete me, String activityId) {
        var id = id(activityId);
        var shard = shards.of(me.athleteId());
        var copied = shard.inTransaction(() -> {
            Saving.lock(shard, me.athleteId(), id);
            var activity = table.find(shard.db(), me.athleteId(), id).orElseThrow(NotFound::new);
            if (activity.isDeleted()) {
                return null;
            }
            var deleted = activity.changed(activity.type(), Activity.State.DELETED);
            boolean copy = table.update(shard.db(), deleted);
            RouteTable.delete(shard.db(), deleted.month(), me.athleteId(), id);
            announcements.changed(shard, deleted);
            return copy ? deleted : null;
        });
        if (copied != null) {
            try {
                archive.delete(copied.month(), me.athleteId(), id, PATIENCE_WHEN_DELETING);
            } catch (RouteArchive.Away e) {
                // the row still says that there is a copy
            }
        }
    }
}
