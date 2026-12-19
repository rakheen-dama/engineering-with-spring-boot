package com.engineeringwithspringboot.strava.activity.web;

import static com.engineeringwithspringboot.strava.activity.web.ActivityController.require;

import com.engineeringwithspringboot.strava.activity.domain.Athletes;
import com.engineeringwithspringboot.strava.activity.feed.Feed;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The list of finished activities: the caller's own, or their friends'. */
@RestController
class FeedController {

    enum Mode { USER, FRIENDS }

    private final Feed feed;
    private final Athletes athletes;

    FeedController(Feed feed, Athletes athletes) {
        this.feed = feed;
        this.athletes = athletes;
    }

    @GetMapping("/v1/feed")
    Feed.Page feed(@RequestHeader(Caller.HEADER) String viewer, @RequestParam(defaultValue = "FRIENDS") Mode mode,
                   @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int size) {
        require(size >= 1 && size <= 100, "size must be 1-100");
        return feed.page(mode == Mode.USER ? List.of(viewer) : athletes.friendsOf(viewer), cursor, size);
    }
}
