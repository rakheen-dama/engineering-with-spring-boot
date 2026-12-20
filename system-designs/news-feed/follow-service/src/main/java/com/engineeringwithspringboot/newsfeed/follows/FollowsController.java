package com.engineeringwithspringboot.newsfeed.follows;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Following (public), and the graph in both directions (feed-service only). */
@RestController
class FollowsController {

    private static final int MOST = 1_000;

    private final FollowStore store;
    private final CelebrityFlag celebrities;

    FollowsController(FollowStore store, CelebrityFlag celebrities) {
        this.store = store;
        this.celebrities = celebrities;
    }

    /** {@code PUT}: following somebody twice is the same as once. */
    @PutMapping("/users/{followee}/follow")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void follow(@RequestHeader("X-User-Id") String follower, @PathVariable String followee) {
        check(valid(follower) && valid(followee), "a user id has 1 to 64 letters, digits, - or _");
        check(!follower.equals(followee), "you can't follow yourself");
        store.follow(follower, followee);
    }

    @GetMapping("/internal/users/{userId}")
    FollowStore.Account account(@PathVariable String userId) {
        return store.account(userId);
    }

    @GetMapping("/internal/users/{userId}/followers")
    FollowStore.Page followers(@PathVariable String userId, @RequestParam(required = false) String after,
                               @RequestParam int limit) {
        check(limit > 0 && limit <= MOST, "limit: 1 to " + MOST);
        return store.followers(userId, after, limit);
    }

    @GetMapping("/internal/users/{userId}/followees")
    FollowStore.Page followees(@PathVariable String userId, @RequestParam(required = false) String after,
                               @RequestParam int limit) {
        check(limit > 0 && limit <= MOST, "limit: 1 to " + MOST);
        return store.followees(userId, after, limit);
    }

    @GetMapping("/internal/users/{userId}/followed-celebrities")
    List<String> followedCelebrities(@PathVariable String userId) {
        return celebrities.followedBy(userId);
    }

    private static boolean valid(String id) {
        return id.matches("[A-Za-z0-9_-]{1,64}");
    }

    private static void check(boolean ok, String rule) {
        if (!ok) {
            throw new IllegalArgumentException(rule);
        }
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
