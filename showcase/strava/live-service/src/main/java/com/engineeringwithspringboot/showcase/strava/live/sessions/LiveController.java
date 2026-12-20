package com.engineeringwithspringboot.showcase.strava.live.sessions;

import com.engineeringwithspringboot.showcase.strava.live.support.Refused.Code;
import com.engineeringwithspringboot.showcase.strava.live.web.AthleteId;
import com.engineeringwithspringboot.showcase.strava.live.web.Caller;
import com.engineeringwithspringboot.showcase.strava.live.web.MayAnswer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Phones say where they are, friends ask. */
@RestController
class LiveController {

    private static final long LARGEST_CURSOR = 9_007_199_254_740_991L;       // 2^53 - 1: scores and JavaScript's numbers

    private final LiveSessions sessions;

    LiveController(LiveSessions sessions) {
        this.sessions = sessions;
    }

    @Operation(operationId = "friendsOut", summary = "Which friends are out right now")
    @GetMapping("/api/live")
    @MayAnswer({Code.BEING_REBUILT, Code.LIVE_UNAVAILABLE})
    FriendsOut friendsOut(@Caller String athlete) {
        return sessions.friendsOut(athlete);
    }

    @Operation(operationId = "shareLive", summary = "Where the caller is now")
    @PostMapping("/api/athletes/{athleteId}/live")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @MayAnswer({Code.INVALID_REQUEST, Code.NOT_YOURS, Code.LIVE_UNAVAILABLE})
    void shareLive(@Caller(themself = true) String athlete, @PathVariable String athleteId, @Valid @RequestBody LiveUpdate update) {
        update.check(Instant.now());
        sessions.update(athlete, update);
    }

    @Operation(operationId = "follow", summary = "What is new since the last poll")
    @GetMapping("/api/athletes/{athleteId}/live")
    @MayAnswer({Code.NOT_LIVE, Code.BEING_REBUILT, Code.LIVE_UNAVAILABLE})
    LiveView follow(@Caller String viewer, @PathVariable @AthleteId String athleteId,
            @Parameter(description = "activityId of the last answer") @RequestParam(required = false) UUID activity,
            @Parameter(description = "next of the last answer") @RequestParam(defaultValue = "0")
            @PositiveOrZero(message = "must not be negative") @Max(value = LARGEST_CURSOR, message = "is too large") long since) {
        return sessions.view(viewer, athleteId, activity, since);
    }
}
