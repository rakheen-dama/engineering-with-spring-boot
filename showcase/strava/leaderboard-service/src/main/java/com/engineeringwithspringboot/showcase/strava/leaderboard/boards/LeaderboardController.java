package com.engineeringwithspringboot.showcase.strava.leaderboard.boards;

import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Refused.Code;
import com.engineeringwithspringboot.showcase.strava.leaderboard.web.Caller;
import com.engineeringwithspringboot.showcase.strava.leaderboard.web.MayAnswer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class LeaderboardController {

    private final Leaderboards leaderboards;

    LeaderboardController(Leaderboards leaderboards) {
        this.leaderboards = leaderboards;
    }

    @Operation(operationId = "leaderboard", summary = "A board, and the caller's place on it")
    @GetMapping("/api/leaderboards/{type}")
    @MayAnswer({Code.INVALID_REQUEST, Code.BEING_REBUILT, Code.LEADERBOARDS_UNAVAILABLE})
    Leaderboard leaderboard(@Caller String athlete, @PathVariable ActivityType type,
            @Parameter(description = "world, or a country") @RequestParam(defaultValue = Board.WORLD)
            @Pattern(regexp = "world|[A-Z]{2}", message = "must be world or two capital letters") String region,
            @RequestParam(defaultValue = "all-time")
            @Pattern(regexp = "day|week|month|all-time", message = "must be day, week, month or all-time") String window,
            @RequestParam(defaultValue = "10") @Min(value = 1, message = "must be 1 to 100")
            @Max(value = 100, message = "must be 1 to 100") int limit) {
        return leaderboards.read(type, region, Window.of(window), limit, athlete);
    }
}
