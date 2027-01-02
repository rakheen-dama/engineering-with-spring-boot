package com.engineeringwithspringboot.showcase.instagram.feed.read;

import com.engineeringwithspringboot.showcase.instagram.feed.PostRef;
import com.engineeringwithspringboot.showcase.instagram.feed.feeds.FanOuts;
import com.engineeringwithspringboot.showcase.instagram.feed.neighbours.Post;
import com.engineeringwithspringboot.showcase.instagram.feed.neighbours.Posts;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Away;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Refused;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Refused.Code;
import com.engineeringwithspringboot.showcase.instagram.feed.web.Caller;
import com.engineeringwithspringboot.showcase.instagram.feed.web.MayAnswer;
import com.engineeringwithspringboot.showcase.instagram.feed.web.PostId;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FeedController {

    private static final int NEWEST = 20;
    private static final String LIMITS = "must be from 1 to 50";

    @Schema(name = "Feed", requiredProperties = {"items", "nextCursor", "partial", "missing", "source", "revision", "facts"})
    record FeedPage(List<Post> items,
                    @Schema(description = "null is the end only when partial is false", types = {"string", "null"}) String nextCursor,
                    @Schema(description = "something may be missing that can't be had right now") boolean partial,
                    @Schema(description = "when partial: what", types = {"string", "null"}) Missing missing,
                    @Schema(description = "built: from all accounts followed, on the spot") Source source,
                    @Schema(description = "one more whenever a follow or an unfollow has changed the stored feed") long revision, List<Fact> facts) {
    }

    @Schema(requiredProperties = {"items", "revision", "partial"})
    record Newest(List<PostRef> items, long revision, boolean partial) {
    }

    @Schema(requiredProperties = {"copies", "parts", "popular", "facts"})
    record Copies(@Schema(description = "feeds it is in, of readers who were here lately") long copies,
                  @Schema(description = "parts of the fan-out that are done: one for every 500 followers") int parts,
                  @Schema(description = "the author is popular: nobody gets a copy") boolean popular, List<Fact> facts) {
    }

    private final Feed feed;
    private final Posts posts;
    private final FanOuts fanOuts;

    FeedController(Feed feed, Posts posts, FanOuts fanOuts) {
        this.feed = feed;
        this.posts = posts;
        this.fanOuts = fanOuts;
    }

    @Operation(operationId = "feed", summary = "What those the caller follows have posted, newest first",
            description = "503 `posts-unavailable` when post-service doesn't answer. Without follow-service: 200 with `partial`, within a second.")
    @MayAnswer({Code.INVALID_REQUEST, Code.BUSY, Code.DATABASE_UNAVAILABLE, Code.POSTS_UNAVAILABLE})
    @GetMapping("/api/feed")
    FeedPage feed(@Caller String me,
                  @RequestParam(defaultValue = "20") @Min(value = 1, message = LIMITS) @Max(value = 50, message = LIMITS) int limit,
                  @Parameter(description = "nextCursor of the page before") @RequestParam(required = false) @PostId String cursor) {
        var page = feed.page(me, cursor, limit);
        var ids = page.posts().stream().map(PostRef::postId).toList();
        var facts = new ArrayList<>(page.facts());
        var items = ids.isEmpty() ? List.<Post>of() : posts(ids, facts);
        boolean partial = page.missing() != null;
        boolean ended = ids.isEmpty() || ids.size() < limit && !partial;
        return new FeedPage(items, ended ? null : ids.getLast(), partial, page.missing(), page.source(), page.revision(), facts);
    }

    /** In the feed's order. One that isn't there is left out. */
    private List<Post> posts(List<String> ids, List<Fact> facts) {
        try {
            var batch = posts.byIds(ids);
            facts.add(Fact.cache(batch.cache()));
            var found = batch.items().stream().collect(Collectors.toMap(Post::id, Function.identity()));
            return ids.stream().map(found::get).filter(Objects::nonNull).toList();
        } catch (Away e) {
            throw new Refused(Code.POSTS_UNAVAILABLE);
        }
    }

    @Operation(operationId = "newest", summary = "The ids at the top of the feed",
            description = "Asked every 3 s. Reads only what is stored, and the popular accounts' newest. Never an error because of a "
                    + "neighbour: then `partial`.")
    @MayAnswer({Code.BUSY, Code.DATABASE_UNAVAILABLE})
    @GetMapping("/api/feed/newest")
    Newest newest(@Caller String me) {
        var page = feed.newest(me, NEWEST);
        return new Newest(page.posts(), page.revision(), page.missing() != null);
    }

    @Operation(operationId = "copies", summary = "How many feeds it was copied to",
            description = "So far. feed-service doesn't know posts: for an id nobody has, and until a worker got to it, `parts` is 0. Kept 7 days.")
    @MayAnswer({Code.INVALID_REQUEST, Code.BUSY, Code.DATABASE_UNAVAILABLE})
    @GetMapping("/api/posts/{postId}/copies")
    Copies copies(@Caller String me, @PathVariable @PostId String postId) {
        var copies = fanOuts.of(postId);
        return new Copies(copies.copies(), copies.parts(), copies.popular(), copies.parts() == 0 ? List.of() : List.of(Fact.copied(copies)));
    }
}
