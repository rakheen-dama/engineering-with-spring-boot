package com.engineeringwithspringboot.strava.live;

import io.lettuce.core.RedisException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Phones post their points; friends poll. */
@RestController
class LiveController {

    private static final Logger log = LoggerFactory.getLogger(LiveController.class);
    private static final int MAX_POINTS = 100;

    private final LiveSessions sessions;
    private final Friendships friendships;

    LiveController(LiveSessions sessions, Friendships friendships) {
        this.sessions = sessions;
        this.friendships = friendships;
    }

    @PostMapping("/v1/athletes/{athleteId}/live")
    ResponseEntity<Void> update(@RequestHeader("X-Athlete-Id") String caller, @PathVariable String athleteId,
                                @RequestBody LiveSessions.Update update) {
        if (!caller.equals(athleteId)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();     // nobody moves for somebody else
        }
        if (update.activityId() == null || update.type() == null || update.state() == null || update.points() == null
                || update.points().size() > MAX_POINTS || update.distanceMeters() < 0 || update.movingSeconds() < 0) {
            throw new IllegalArgumentException("send activityId, type, state, a distance and a time of 0 or more, and at most "
                    + MAX_POINTS + " points");
        }
        sessions.update(athleteId, update);
        return ResponseEntity.noContent().build();
    }

    /** The caller's cursor is (activity, since): the activity it was following, and {@code next} from its last poll. */
    @GetMapping("/v1/athletes/{athleteId}/live")
    ResponseEntity<LiveSessions.View> follow(@RequestHeader("X-Athlete-Id") String viewer,
                                             @PathVariable String athleteId,
                                             @RequestParam(defaultValue = "") String activity,
                                             @RequestParam(defaultValue = "0") long since) {
        if (!friendships.mayFollow(viewer, athleteId)) {
            return ResponseEntity.notFound().build();          // a stranger can't tell whether they are live
        }
        return ResponseEntity.of(sessions.view(athleteId, activity, since));
    }

    @GetMapping("/internal/live/{athleteId}/{activityId}/points")
    List<LivePoint> points(@PathVariable String athleteId, @PathVariable String activityId) {
        return sessions.pointsOf(athleteId, activityId);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(RedisException.class)
    ProblemDetail unavailable(RedisException e) {
        log.warn("Redis did not answer: {}", e.toString());
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "live is unavailable");
    }
}
