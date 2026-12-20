package com.engineeringwithspringboot.newsfeed.feed.read;

import com.engineeringwithspringboot.newsfeed.feed.PostRef;
import com.engineeringwithspringboot.newsfeed.feed.neighbours.Posts;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;

/** {@code GET /feed}: which posts, then their text. */
@RestController
class FeedController {

    private static final Logger log = LoggerFactory.getLogger(FeedController.class);
    private static final int MOST = 50;

    /** {@code partial}: some posts are missing for the moment (episode 11). */
    record Feed(List<Posts.Post> items, String nextCursor, boolean partial) {
    }

    private final FeedBuild feed;
    private final Posts posts;
    private final Cursors cursors;

    FeedController(FeedBuild feed, Posts posts, Cursors cursors) {
        this.feed = feed;
        this.posts = posts;
        this.cursors = cursors;
    }

    @GetMapping("/feed")
    Feed read(@RequestHeader("X-User-Id") String userId, @RequestParam(defaultValue = "20") int pageSize,
              @RequestParam(required = false) String cursor) {
        check(userId.matches("[A-Za-z0-9_-]{1,64}"), "a user id has 1 to 64 letters, digits, - or _");
        check(pageSize > 0 && pageSize <= MOST, "pageSize: 1 to " + MOST);
        var page = feed.page(userId, cursors.before(cursor), pageSize);
        var ids = page.posts().stream().map(PostRef::postId).toList();
        var texts = posts.byIds(ids).stream().collect(Collectors.toMap(Posts.Post::postId, Function.identity()));
        return new Feed(ids.stream().map(texts::get).filter(Objects::nonNull).toList(),
                ids.isEmpty() || ids.size() < pageSize && !page.partial() ? null : cursors.after(ids.getLast()),
                page.partial());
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

    @ExceptionHandler(RestClientException.class)
    ProblemDetail unavailable(RestClientException e) {
        log.warn("no feed: {}", e.toString());
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "the feed is unavailable for the moment");
    }
}
