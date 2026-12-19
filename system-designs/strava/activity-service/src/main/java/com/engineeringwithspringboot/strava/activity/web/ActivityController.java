package com.engineeringwithspringboot.strava.activity.web;

import com.engineeringwithspringboot.strava.activity.domain.Activities;
import com.engineeringwithspringboot.strava.activity.domain.Activity;
import com.engineeringwithspringboot.strava.activity.domain.ActivityType;
import com.engineeringwithspringboot.strava.activity.domain.GpsPoint;
import com.engineeringwithspringboot.strava.activity.domain.StateChange;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * An athlete's activities. The athlete is in the path: it decides the shard (episode 7). Only they may write them; who
 * may read one is decided by {@link Activities#detail}.
 */
@RestController
@RequestMapping("/v1/athletes/{athleteId}/activities")
class ActivityController {

    private static final int MAX_POINTS_PER_REQUEST = 5_000;
    private static final int MAX_POINTS = 200_000;          // 4 days at one point every 2 seconds

    record Start(ActivityType type, Instant at) {
    }

    /** A state change, or a correction of the type. */
    record Change(StateChange.State state, Instant at, ActivityType type) {
    }

    record Complete(ActivityType type, List<StateChange> states, int points) {
    }

    record Detail(UUID activityId, String athleteId, ActivityType type, Activity.State state, List<StateChange> states,
                  Instant startedAt, Instant endedAt, int distanceMeters, int movingSeconds, int elapsedSeconds,
                  int points, List<GpsPoint> route) {

        static Detail of(Activity a, List<GpsPoint> route) {
            return new Detail(a.id(), a.athleteId(), a.type(), a.state(), a.states(), a.startedAt(), a.endedAt(),
                    a.distanceMeters(), a.movingSeconds(), a.elapsedSeconds(), a.points(), route);
        }
    }

    private final Activities activities;

    ActivityController(Activities activities) {
        this.activities = activities;
    }

    // The source's API: the server names the activity and places the points (phone.sync=append).

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Detail start(@RequestHeader(Caller.HEADER) String caller, @PathVariable String athleteId, @RequestBody Start body) {
        Caller.requireSelf(caller, athleteId);
        require(body.type != null && body.at != null, "type and at are required");
        return Detail.of(activities.start(athleteId, body.type, body.at), null);
    }

    @PostMapping("/{id}/points")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void append(@RequestHeader(Caller.HEADER) String caller,
                @PathVariable String athleteId, @PathVariable UUID id, @RequestBody List<GpsPoint> points) {
        Caller.requireSelf(caller, athleteId);
        requirePoints(points);
        activities.append(athleteId, id, points);
    }

    @PatchMapping("/{id}")
    Detail change(@RequestHeader(Caller.HEADER) String caller,
                  @PathVariable String athleteId, @PathVariable UUID id, @RequestBody Change body) {
        Caller.requireSelf(caller, athleteId);
        require((body.state == null) != (body.type == null), "send either state and at, or type");
        return Detail.of(body.type != null ? activities.changeType(athleteId, id, body.type)
                : activities.changeState(athleteId, id, new StateChange(body.state, body.at)), null);
    }

    // The phone names everything, so every request can be repeated (phone.sync=idempotent).

    @PutMapping("/{id}/points/{first}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void putPoints(@RequestHeader(Caller.HEADER) String caller,
                   @PathVariable String athleteId, @PathVariable UUID id, @PathVariable int first,
                   @RequestBody List<GpsPoint> points) {
        Caller.requireSelf(caller, athleteId);
        requirePoints(points);
        require(first >= 0 && first + points.size() <= MAX_POINTS, "points must be positions 0-" + MAX_POINTS);
        activities.putPoints(athleteId, id, first, points);
    }

    /** 200 with the saved activity, or 409 with {@code missingFrom}: the first position the server doesn't have. */
    @PutMapping("/{id}")
    ResponseEntity<?> complete(@RequestHeader(Caller.HEADER) String caller,
                               @PathVariable String athleteId, @PathVariable UUID id, @RequestBody Complete body) {
        Caller.requireSelf(caller, athleteId);
        require(body.type != null, "type is required");
        require(body.points >= 0 && body.points <= MAX_POINTS, "points must be 0-" + MAX_POINTS);
        var completion = activities.complete(athleteId, id, body.type, body.states, body.points);
        if (completion.missingFrom() != null) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("missingFrom", completion.missingFrom()));
        }
        return ResponseEntity.ok(Detail.of(completion.activity(), null));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@RequestHeader(Caller.HEADER) String caller, @PathVariable String athleteId, @PathVariable UUID id) {
        Caller.requireSelf(caller, athleteId);
        activities.delete(athleteId, id);
    }

    @GetMapping("/{id}")
    Detail detail(@RequestHeader(Caller.HEADER) String viewer, @PathVariable String athleteId, @PathVariable UUID id) {
        var detail = activities.detail(viewer, athleteId, id);
        return Detail.of(detail.activity(), detail.route());
    }

    private static void requirePoints(List<GpsPoint> points) {
        require(!points.isEmpty() && points.size() <= MAX_POINTS_PER_REQUEST && !points.contains(null),
                "send 1-" + MAX_POINTS_PER_REQUEST + " points");
    }

    static void require(boolean ok, String message) {
        if (!ok) {
            throw new IllegalArgumentException(message);
        }
    }
}
