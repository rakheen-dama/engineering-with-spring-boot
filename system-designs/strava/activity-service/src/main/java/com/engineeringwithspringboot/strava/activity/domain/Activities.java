package com.engineeringwithspringboot.strava.activity.domain;

import com.engineeringwithspringboot.strava.activity.archive.ArchiveStorage;
import com.engineeringwithspringboot.strava.activity.publish.Publisher;
import com.engineeringwithspringboot.strava.activity.route.RouteStore;
import com.engineeringwithspringboot.strava.activity.shard.Shard;
import com.engineeringwithspringboot.strava.activity.shard.Shards;
import com.engineeringwithspringboot.strava.activity.stats.ActivityStats;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.exception.SdkException;

/**
 * An activity's life on the server. There are two ways in, and the phone chooses (episode 5):
 * <ul>
 *   <li>the source's API: {@link #start}, {@link #append} points, {@link #changeState} until COMPLETE. The server
 *       makes the id and places the points, so it can't tell a repeated request from a new one;
 *   <li>the phone names everything: {@link #putPoints} at a position, then {@link #complete} with the phone's id, the
 *       whole state log and how many points there are. Every request can be repeated.
 * </ul>
 */
@Service
public class Activities {

    /** The result of completing: the saved activity, or the position of the first point the server doesn't have. */
    public record Completion(Activity activity, Integer missingFrom) {
    }

    public record Detail(Activity activity, List<GpsPoint> route) {
    }

    private static final Logger log = LoggerFactory.getLogger(Activities.class);

    private final Shards shards;
    private final Athletes athletes;
    private final ActivityTable table;
    private final ActivityStats stats;
    private final RouteStore routes;
    private final RouteSource source;
    private final ArchiveStorage archive;
    private final Publisher publisher;
    private final InstantSource clock;

    Activities(Shards shards, Athletes athletes, ActivityTable table, ActivityStats stats, RouteStore routes,
               RouteSource source, ArchiveStorage archive, Publisher publisher, InstantSource clock) {
        this.shards = shards;
        this.athletes = athletes;
        this.table = table;
        this.stats = stats;
        this.routes = routes;
        this.source = source;
        this.archive = archive;
        this.publisher = publisher;
        this.clock = clock;
    }

    public Activity start(String athleteId, ActivityType type, Instant at) {
        athletes.countryOf(athleteId);                       // 404 for an unknown athlete, before anything is written
        var id = ActivityIds.at(at);
        var db = shards.ofActivity(athleteId, id).db();
        table.insertIfAbsent(db, athleteId, id, type, new StateChange(StateChange.State.STARTED, at),
                clock.instant());
        return table.find(db, athleteId, id).orElseThrow();
    }

    public void append(String athleteId, UUID id, List<GpsPoint> points) {
        var shard = shards.ofActivity(athleteId, id);
        shard.inTransaction(() -> {
            if (table.lock(shard.db(), athleteId, id).state() == Activity.State.RECORDING) {
                UploadChunks.append(shard.db(), athleteId, id, points, clock.instant());
            }
            return null;
        });
    }

    public Activity changeState(String athleteId, UUID id, StateChange change) {
        var shard = shards.ofActivity(athleteId, id);
        if (change.state() != StateChange.State.COMPLETE) {
            return shard.inTransaction(() -> {
                var current = table.lock(shard.db(), athleteId, id);
                if (current.state() != Activity.State.RECORDING) {
                    return current;
                }
                var changed = withStates(current, append(current.states(), change));
                table.update(shard.db(), changed);
                return changed;
            });
        }
        var current = table.find(shard.db(), athleteId, id)
                .orElseThrow(() -> new NotFoundException("no activity " + id));
        if (current.state() != Activity.State.RECORDING) {
            return current;
        }
        // The log is added to under the row's lock: a pause that is being saved at this moment must not get lost.
        return finish(shard, athleteId, id, current.type(), current.states(),
                latest -> append(latest.states(), change), null).activity();
    }

    public void putPoints(String athleteId, UUID id, int first, List<GpsPoint> points) {
        ActivityIds.startOf(id);
        athletes.countryOf(athleteId);
        var shard = shards.ofActivity(athleteId, id);
        shard.inTransaction(() -> {
            if (table.takesPoints(shard.db(), athleteId, id)) {
                UploadChunks.put(shard.db(), athleteId, id, first, points, clock.instant());
            }
            return null;
        });
    }

    public Completion complete(String athleteId, UUID id, ActivityType type, List<StateChange> states, int points) {
        ActivityIds.startOf(id);
        StateChange.validate(states);
        return finish(shards.ofActivity(athleteId, id), athleteId, id, type, states, latest -> states, points);
    }

    /**
     * Everything a save does is one transaction on one shard: stats, route, state, and the event for the others.
     *
     * @param known the state log as far as it is known now (its start decides the route's month)
     * @param log   the whole log, given the activity as it is under its lock
     */
    private Completion finish(Shard shard, String athleteId, UUID id, ActivityType type, List<StateChange> known,
                              Function<Activity, List<StateChange>> log, Integer expected) {
        var country = athletes.countryOf(athleteId);
        var elsewhere = source.route(athleteId, id);          // episode 9's ❌ only; empty for the phone's own upload
        var db = shard.db();
        for (int attempt = 1; ; attempt++) {
            routes.prepare(db, recording(athleteId, id, type, known));
            try {
                var completed = new ActivityEvent[1];
                var completion = shard.inTransaction(() -> {
                    table.lockId(db, athleteId, id);
                    table.insertIfAbsent(db, athleteId, id, type, known.getFirst(), clock.instant());
                    var current = table.lock(db, athleteId, id);
                    if (current.state() != Activity.State.RECORDING) {
                        return new Completion(current, null);   // saved before (or deleted since): a repeat
                    }
                    var route = elsewhere.orElseGet(() -> UploadChunks.assemble(db, athleteId, id));
                    if (expected != null && elsewhere.isEmpty() && route.size() < expected) {
                        return new Completion(current, route.size());
                    }
                    var states = log.apply(current);
                    StateChange.validate(states);
                    var end = states.getLast().at();
                    var computed = stats.of(route, states, end);
                    var done = new Activity(id, athleteId, type, Activity.State.COMPLETE, states,
                            states.getFirst().at(), end, computed.distanceMeters(), computed.movingSeconds(),
                            computed.elapsedSeconds(), route.size(), false, current.version() + 1);
                    table.update(db, done);
                    routes.write(db, done, route);
                    UploadChunks.delete(db, athleteId, id);
                    publisher.changed(db, completed[0] = event(done, country));
                    return new Completion(done, null);
                });
                if (completed[0] != null) {
                    publisher.committed(completed[0]);
                }
                return completion;
            } catch (DataIntegrityViolationException e) {
                // The month's partition was archived away between prepare and write (episode 7b): make it again, once.
                if (attempt == 2) {
                    throw e;
                }
            }
        }
    }

    /** A run saved as a ride by mistake. */
    public Activity changeType(String athleteId, UUID id, ActivityType type) {
        return change(athleteId, id, a -> new Activity(a.id(), a.athleteId(), type, a.state(), a.states(),
                a.startedAt(), a.endedAt(), a.distanceMeters(), a.movingSeconds(), a.elapsedSeconds(), a.points(),
                a.archived(), a.version() + 1));
    }

    public void delete(String athleteId, UUID id) {
        var deleted = change(athleteId, id, a -> new Activity(a.id(), a.athleteId(), a.type(), Activity.State.DELETED,
                a.states(), a.startedAt(), a.endedAt(), a.distanceMeters(), a.movingSeconds(), a.elapsedSeconds(),
                a.points(), a.archived(), a.version() + 1));
        if (table.copied(shards.ofActivity(athleteId, id).db(), athleteId, id)) {
            try {
                archive.delete(deleted);
            } catch (SdkException e) {
                // Deleted for everybody already; the row still says "copied", so the nightly job tries again.
                log.warn("the archived route of {} is still in object storage: {}", id, e.toString());
            }
        }
    }

    private Activity change(String athleteId, UUID id, UnaryOperator<Activity> edit) {
        var country = athletes.countryOf(athleteId);
        var shard = shards.ofActivity(athleteId, id);
        var events = new ArrayList<ActivityEvent>();
        var result = shard.inTransaction(() -> {
            var current = table.lock(shard.db(), athleteId, id);
            if (current.state() != Activity.State.COMPLETE) {
                throw new NotFoundException("no saved activity " + id);
            }
            var edited = edit.apply(current);
            table.update(shard.db(), edited);
            if (edited.state() == Activity.State.DELETED) {
                routes.delete(shard.db(), edited);
            }
            events.add(event(edited, country));
            publisher.changed(shard.db(), events.getFirst());
            return edited;
        });
        events.forEach(publisher::committed);
        return result;
    }

    /** An activity's page: for its athlete, and once it's complete, for their friends. */
    public Detail detail(String viewerId, String athleteId, UUID id) {
        var db = shards.ofActivity(athleteId, id).db();
        if (!athletes.maySee(viewerId, athleteId)) {
            throw new NotFoundException("no activity " + id);
        }
        var activity = table.find(db, athleteId, id).filter(a -> a.state() == Activity.State.COMPLETE
                        || a.state() == Activity.State.RECORDING && viewerId.equals(athleteId))
                .orElseThrow(() -> new NotFoundException("no activity " + id));
        if (activity.state() == Activity.State.RECORDING) {
            var route = UploadChunks.assemble(db, athleteId, id);
            var until = route.isEmpty() ? activity.states().getLast().at() : route.getLast().at();
            var sofar = stats.of(route, activity.states(), until);
            return new Detail(new Activity(id, athleteId, activity.type(), activity.state(), activity.states(),
                    activity.startedAt(), null, sofar.distanceMeters(), sofar.movingSeconds(), sofar.elapsedSeconds(),
                    route.size(), false, activity.version()), route);
        }
        return new Detail(activity, route(activity).or(() -> {
            // Archived between the two reads: the row now says so.
            var again = table.find(db, athleteId, id).orElseThrow(() -> new NotFoundException("no activity " + id));
            return route(again);
        }).orElseThrow(() -> new IllegalStateException("the route of activity " + id + " is missing")));
    }

    private Optional<List<GpsPoint>> route(Activity activity) {
        return activity.archived() ? Optional.of(archive.read(activity))
                : routes.read(shards.ofActivity(activity.athleteId(), activity.id()).db(), activity);
    }

    private static ActivityEvent event(Activity a, String country) {
        return new ActivityEvent(a.id(), a.athleteId(), country, a.type(), a.state(), a.endedAt(), a.distanceMeters(),
                a.version());
    }

    private static Activity recording(String athleteId, UUID id, ActivityType type, List<StateChange> states) {
        return new Activity(id, athleteId, type, Activity.State.RECORDING, states, states.getFirst().at(), null, 0, 0,
                0, 0, false, 1);
    }

    private static Activity withStates(Activity a, List<StateChange> states) {
        return new Activity(a.id(), a.athleteId(), a.type(), a.state(), states, a.startedAt(), a.endedAt(),
                a.distanceMeters(), a.movingSeconds(), a.elapsedSeconds(), a.points(), a.archived(), a.version());
    }

    private static List<StateChange> append(List<StateChange> states, StateChange change) {
        var all = new ArrayList<>(states);
        all.add(change);
        return all;
    }
}
