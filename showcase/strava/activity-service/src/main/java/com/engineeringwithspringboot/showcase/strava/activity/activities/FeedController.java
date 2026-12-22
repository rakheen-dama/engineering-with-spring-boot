package com.engineeringwithspringboot.showcase.strava.activity.activities;

import com.engineeringwithspringboot.showcase.strava.activity.people.Athlete;
import com.engineeringwithspringboot.showcase.strava.activity.web.Caller;
import com.engineeringwithspringboot.showcase.strava.activity.web.Problems;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FeedController {

    private final Feed feed;

    FeedController(Feed feed) {
        this.feed = feed;
    }

    @Operation(operationId = "feed", summary = "Saved activities, newest first (by when they ended)")
    @Problems({400, 401})
    @GetMapping("/api/feed")
    Feed.Page feed(@Caller Athlete me,
                   @Parameter(schema = @Schema(type = "string", allowableValues = {"friends", "me"}, defaultValue = "friends"))
                   @RequestParam(defaultValue = "friends") @Pattern(regexp = "friends|me", message = "must be friends or me") String of,
                   @RequestParam(defaultValue = "20") @Min(value = 1, message = "must be 1 to 50")
                   @Max(value = 50, message = "must be 1 to 50") int limit,
                   @Parameter(description = "nextCursor of the page before; its content means nothing to the caller")
                   @RequestParam(required = false) @Size(max = 200, message = "must be the nextCursor of the page before") String cursor) {
        return of.equals("me") ? feed.ofMe(me, cursor, limit) : feed.ofFriends(me, cursor, limit);
    }
}
