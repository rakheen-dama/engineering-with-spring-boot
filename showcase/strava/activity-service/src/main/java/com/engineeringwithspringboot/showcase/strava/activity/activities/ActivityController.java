package com.engineeringwithspringboot.showcase.strava.activity.activities;

import com.engineeringwithspringboot.showcase.strava.activity.people.Athlete;
import com.engineeringwithspringboot.showcase.strava.activity.people.People;
import com.engineeringwithspringboot.showcase.strava.activity.routes.PackedRoute;
import com.engineeringwithspringboot.showcase.strava.activity.routes.Points;
import com.engineeringwithspringboot.showcase.strava.activity.shards.Shards;
import com.engineeringwithspringboot.showcase.strava.activity.support.Fact;
import com.engineeringwithspringboot.showcase.strava.activity.support.NotFound;
import com.engineeringwithspringboot.showcase.strava.activity.web.Caller;
import com.engineeringwithspringboot.showcase.strava.activity.web.Problems;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/athletes/{athleteId}/activities/{activityId}")
class ActivityController {

    private static final String ID = "a UUIDv7 made by the phone, lower case; its time is the start";
    private static final String MOST_POINTS = "must be 0 to " + Saving.LONGEST;

    record Complete(
            @NotNull(message = "is required") ActivityType type,
            @NotNull(message = "is required") @Size(min = 2, max = 1_000, message = "must be 2 to 1000 state changes")
            List<@Valid @NotNull(message = "is required") StateChange> states,
            @NotNull(message = "is required") @Min(value = 0, message = MOST_POINTS) @Max(value = Saving.LONGEST, message = MOST_POINTS)
            @Schema(description = "how many points the recording has") Integer points) {
    }

    record Correction(@NotNull(message = "is required") ActivityType type) {
    }

    record Route(@Schema(implementation = Points.class) PackedRoute points, List<Fact> facts) {
    }

    private final Saving saving;
    private final Activities activities;
    private final People people;
    private final Shards shards;

    ActivityController(Saving saving, Activities activities, People people, Shards shards) {
        this.saving = saving;
        this.activities = activities;
        this.people = people;
        this.shards = shards;
    }

    @Operation(operationId = "putPoints", summary = "Saving, 1: points at their position",
            description = "May be repeated, may overlap, in any order. 512 KB at most")
    @Problems({400, 401, 403, 411, 413})
    @PutMapping("/points/{first}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void putPoints(@Caller(writes = true) Athlete me, @PathVariable String athleteId,
                   @Parameter(description = ID) @PathVariable String activityId,
                   @Parameter(description = "the position of the first of these points in the recording, from 0")
                   @PathVariable @Min(value = 0, message = "must be 0 to 49999") @Max(value = Saving.LONGEST - 1,
                           message = "must be 0 to 49999") int first,
                   @RequestBody Points points) {
        saving.putPoints(me, activityId, first, points);
    }

    @Operation(operationId = "completeActivity", summary = "Saving, 2: that was all of it")
    @Problems({400, 401, 403, 409})
    @PutMapping
    ActivityPage complete(@Caller(writes = true) Athlete me, @PathVariable String athleteId,
                          @Parameter(description = ID) @PathVariable String activityId, @Valid @RequestBody Complete complete) {
        var saved = saving.complete(me, activityId, complete.type(), complete.states(), complete.points());
        var fact = saved.bytes() == null ? new Fact("saved-before", "saved before: this request changed nothing")
                : new Fact("saved", "%s as %s, saved with one event in one transaction".formatted(
                        Fact.count(saved.activity().points(), "point"), Fact.size(saved.bytes())));
        return ActivityPage.of(saved.activity(), me, List.of(shards.of(me.athleteId()).fact(), fact));
    }

    @Operation(operationId = "activity", summary = "An activity, for its athlete and their friends",
            description = "Without its route, so it answers while object storage is away. 404 not-found: no such activity, not "
                    + "complete, deleted, or not the caller's to see")
    @Problems(404)
    @GetMapping
    ActivityPage activity(@Caller Athlete me, @PathVariable String athleteId,
                          @Parameter(description = ID) @PathVariable String activityId) {
        var activity = activities.visible(me, athleteId, activityId);
        return page(activity, me.athleteId().equals(athleteId) ? me : people.find(athleteId).orElseThrow(NotFound::new));
    }

    private ActivityPage page(Activity activity, Athlete athlete) {
        return ActivityPage.of(activity, athlete, List.of(shards.of(athlete.athleteId()).fact()));
    }

    @Operation(operationId = "correctActivity", summary = "A run saved as a ride, or the other way round",
            description = "May be repeated; the same type again changes nothing")
    @Problems({403, 404})
    @PatchMapping
    ActivityPage correct(@Caller(writes = true) Athlete me, @PathVariable String athleteId,
                         @Parameter(description = ID) @PathVariable String activityId, @Valid @RequestBody Correction correction) {
        return page(activities.correct(me, activityId, correction.type()), me);
    }

    @Operation(operationId = "deleteActivity", summary = "Delete it, for good",
            description = "May be repeated. 404 only if the caller never saved it. Needs no object storage")
    @Problems({403, 404})
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@Caller(writes = true) Athlete me, @PathVariable String athleteId,
                @Parameter(description = ID) @PathVariable String activityId) {
        activities.delete(me, activityId);
    }

    @Operation(operationId = "route", summary = "The whole route, for whoever may see the activity",
            description = "From Postgres, or from object storage once the month is archived. 503 storage-unavailable when that doesn't answer")
    @Problems({404, 503})
    @GetMapping("/route")
    Route route(@Caller Athlete me, @PathVariable String athleteId, @Parameter(description = ID) @PathVariable String activityId) {
        var route = activities.route(me, athleteId, activityId);
        return new Route(route.points(), List.of(route.fact()));
    }
}
