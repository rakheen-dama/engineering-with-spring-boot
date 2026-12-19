package com.engineeringwithspringboot.strava.leaderboard.web;

import com.engineeringwithspringboot.strava.leaderboard.board.Boards;
import com.engineeringwithspringboot.strava.leaderboard.board.Entry;
import com.engineeringwithspringboot.strava.leaderboard.effort.ActivityEvent;
import com.engineeringwithspringboot.strava.leaderboard.effort.ActivityEvents;
import com.engineeringwithspringboot.strava.leaderboard.read.Totals;
import com.engineeringwithspringboot.strava.leaderboard.window.Windows;
import io.lettuce.core.RedisException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class LeaderboardController {

    private static final Logger log = LoggerFactory.getLogger(LeaderboardController.class);

    enum Type { RUN, RIDE }

    record Leaderboard(Type type, String region, String window, List<Entry> entries) {
    }

    record Place(Type type, String region, long rank, long metres) {
    }

    private final Totals totals;
    private final Windows windows;
    private final Boards boards;
    private final ActivityEvents events;

    LeaderboardController(Totals totals, Windows windows, Boards boards, ActivityEvents events) {
        this.totals = totals;
        this.windows = windows;
        this.boards = boards;
        this.events = events;
    }

    @GetMapping("/v1/leaderboards/{type}")
    Leaderboard top(@PathVariable Type type, @RequestParam(defaultValue = Boards.WORLD) String region,
                    @RequestParam(defaultValue = "all-time") String window, @RequestParam(defaultValue = "10") int k) {
        if (k < 1 || k > 100) {
            throw new IllegalArgumentException("k must be 1-100");
        }
        requireRegion(region);
        var entries = switch (window) {
            case "all-time" -> totals.top(type.name(), region, k);
            case "day" -> windows.top(type.name(), region, boards.today(), 1, k);
            case "week" -> windows.top(type.name(), region, boards.today(), 7, k);
            case "month" -> windows.top(type.name(), region, boards.today(), 30, k);
            default -> throw new IllegalArgumentException("window must be all-time, day, week or month");
        };
        return new Leaderboard(type, region, window, entries);
    }

    /** An athlete's all-time place: 1 is the leader. */
    @GetMapping("/v1/leaderboards/{type}/athletes/{athleteId}")
    ResponseEntity<Place> place(@PathVariable Type type, @PathVariable String athleteId,
                                @RequestParam(defaultValue = Boards.WORLD) String region) {
        requireRegion(region);
        var board = boards.total(type.name(), region);
        var rank = boards.rank(board, athleteId);
        return rank.isEmpty() ? ResponseEntity.notFound().build()
                : ResponseEntity.ok(new Place(type, region, rank.getAsLong() + 1, boards.metres(board, athleteId)));
    }

    /** Episode 10's ❌ option only: activity-service tells this service itself. */
    @PostMapping("/internal/activities")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void activity(@RequestBody ActivityEvent event) {
        events.apply(event);
    }

    private static void requireRegion(String region) {
        if (!region.equals(Boards.WORLD) && !region.matches("[A-Z]{2}")) {
            throw new IllegalArgumentException("region must be world or two capital letters");
        }
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler({RedisException.class, DataAccessException.class})
    ProblemDetail unavailable(Exception e) {
        log.warn("a store did not answer: {}", e.toString());
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "leaderboards are unavailable");
    }
}
