package com.engineeringwithspringboot.showcase.instagram.post.posts;

import static com.engineeringwithspringboot.showcase.instagram.post.support.Refused.Code.NOT_FOUND;

import com.engineeringwithspringboot.showcase.instagram.post.support.Fact;
import com.engineeringwithspringboot.showcase.instagram.post.support.Ids;
import com.engineeringwithspringboot.showcase.instagram.post.support.Refused;
import com.engineeringwithspringboot.showcase.instagram.post.web.Caller;
import com.engineeringwithspringboot.showcase.instagram.post.web.MayAnswer;
import com.engineeringwithspringboot.showcase.instagram.post.web.UserId;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PostsController {

    record OnePost(@JsonUnwrapped PostView post, List<Fact> facts) {
    }

    record PostPage(List<PostView> items, @Schema(nullable = true, description = "null on the last page") String nextCursor,
                    @Schema(nullable = true, description = "on the first page, else null. 1000 means 1,000 or more") Integer total, List<Fact> facts) {
    }

    private final PostTable table;
    private final PostCache cache;

    PostsController(PostTable table, PostCache cache) {
        this.table = table;
        this.cache = cache;
    }

    @Operation(operationId = "post", summary = "One post", description = "404 for what isn't a post, a draft's id included, whoever asks")
    @MayAnswer(NOT_FOUND)
    @GetMapping("/api/posts/{postId}")
    OnePost post(@Caller String person, @PathVariable String postId) {
        var read = cache.read(List.of(Ids.there(postId)));
        if (read.posts().isEmpty()) {
            throw new Refused(NOT_FOUND);
        }
        return new OnePost(read.posts().getFirst(), read.facts());
    }

    @Operation(operationId = "postsOf", summary = "A person's posts, newest first",
            description = "This service doesn't know people: an id nobody has gets an empty list")
    @GetMapping("/api/people/{personId}/posts")
    PostPage postsOf(@Caller String person, @PathVariable @UserId String personId,
                     @RequestParam(defaultValue = "20") @Min(1) @Max(50) int limit,
                     @Parameter(description = "nextCursor of the page before") @RequestParam(required = false) String cursor) {
        var refs = table.byAuthor(personId, Ids.valid("cursor", cursor), limit + 1);
        var ids = refs.stream().limit(limit).map(Post.Ref::postId).toList();
        var read = cache.read(ids);
        return new PostPage(read.posts(), refs.size() > limit ? ids.getLast() : null, cursor == null ? table.count(personId) : null, read.facts());
    }
}
