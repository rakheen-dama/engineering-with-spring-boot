package com.engineeringwithspringboot.showcase.instagram.post.posts;

import com.engineeringwithspringboot.showcase.instagram.post.support.Ids;
import com.engineeringwithspringboot.showcase.instagram.post.web.UserId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** For feed-service only (contracts/openapi/internal-api.yaml). */
@RestController
class FeedsController {

    record Wanted(@NotNull @Size(max = 100) List<@NotNull String> postIds) {
    }

    record Posts(List<PostView> items, PostCache.Source cache) {
    }

    record Authors(@NotNull @Size(max = 1000) List<@NotNull @Pattern(regexp = UserId.FORM, message = "must be a person's id") String> authorIds,
                   String before, @NotNull @Min(1) @Max(200) Integer limit) {
    }

    record Refs(List<Post.Ref> items) {
    }

    private final PostTable table;
    private final PostCache cache;
    private final AuthorsPosts authorsPosts;

    FeedsController(PostTable table, PostCache cache, AuthorsPosts authorsPosts) {
        this.table = table;
        this.cache = cache;
        this.authorsPosts = authorsPosts;
    }

    @PostMapping("/internal/posts/batch")
    Posts postsByIds(@Valid @RequestBody Wanted wanted) {
        for (int i = 0; i < wanted.postIds().size(); i++) {
            Ids.valid("postIds[" + i + "]", wanted.postIds().get(i));
        }
        var read = cache.read(wanted.postIds());
        return new Posts(read.posts(), read.cache());
    }

    @GetMapping("/internal/authors/{authorId}/posts")
    Refs postsByAuthor(@PathVariable @UserId String authorId, @RequestParam(required = false) String before,
                       @RequestParam @Min(1) @Max(200) int limit) {
        return new Refs(table.byAuthor(authorId, Ids.valid("before", before), limit));
    }

    @PostMapping("/internal/authors/posts")
    Refs postsByAuthors(@Valid @RequestBody Authors authors) {
        return new Refs(authorsPosts.newest(authors.authorIds(), Ids.valid("before", authors.before()), authors.limit()));
    }
}
