package com.engineeringwithspringboot.newsfeed.posts;

import com.engineeringwithspringboot.newsfeed.posts.cache.PostReads;
import com.engineeringwithspringboot.newsfeed.posts.publish.Publisher;
import com.engineeringwithspringboot.newsfeed.posts.publish.Publisher.NotPublished;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Posting and editing (public), and reading by id or by author (feed-service only). {@code X-User-Id} stands in for the
 * signed-in user, as the source assumes.
 */
@RestController
class PostsController {

    private static final Logger log = LoggerFactory.getLogger(PostsController.class);
    private static final int MOST_CHARACTERS = 2_000;
    private static final int MOST_IDS = 100;
    private static final int MOST_AUTHORS = 1_000;
    private static final int MOST_REFS = 200;

    record Draft(String content) {
    }

    record Ids(List<String> postIds) {
    }

    record Authors(List<String> authorIds, String before, int limit) {
    }

    private final PostStore store;
    private final PostReads reads;
    private final Publisher publisher;

    PostsController(PostStore store, PostReads reads, Publisher publisher) {
        this.store = store;
        this.reads = reads;
        this.publisher = publisher;
    }

    @PostMapping("/posts")
    @ResponseStatus(HttpStatus.CREATED)
    Post create(@RequestHeader("X-User-Id") String author, @RequestBody Draft draft) {
        var post = store.create(user(author), text(draft));
        publisher.saved(post);
        return post;
    }

    @PutMapping("/posts/{postId}")
    ResponseEntity<Post> edit(@RequestHeader("X-User-Id") String author, @PathVariable String postId,
                              @RequestBody Draft draft) {
        var edited = store.edit(user(author), postId, text(draft));
        edited.ifPresent(post -> reads.changed(postId));
        return ResponseEntity.of(edited);
    }

    @PostMapping("/internal/posts/batch")
    List<Post> byIds(@RequestBody Ids ask) {
        check(ask.postIds() != null && ask.postIds().size() <= MOST_IDS, "at most " + MOST_IDS + " ids");
        return reads.byIds(ask.postIds().stream().distinct().toList());
    }

    @GetMapping("/internal/authors/{authorId}/posts")
    List<Post.Ref> byAuthor(@PathVariable String authorId, @RequestParam(required = false) String before,
                            @RequestParam int limit) {
        check(limit > 0 && limit <= MOST_REFS, "limit: 1 to " + MOST_REFS);
        return store.byAuthor(authorId, before, limit);
    }

    @PostMapping("/internal/authors/posts")
    List<Post.Ref> byAuthors(@RequestBody Authors ask) {
        check(ask.authorIds() != null && ask.authorIds().size() <= MOST_AUTHORS && ask.limit() > 0
                && ask.limit() <= MOST_REFS, "at most " + MOST_AUTHORS + " authors, limit: 1 to " + MOST_REFS);
        return store.byAuthors(ask.authorIds(), ask.before(), ask.limit());
    }

    private static String text(Draft draft) {
        check(draft.content() != null && !draft.content().isBlank() && draft.content().length() <= MOST_CHARACTERS,
                "a post has 1 to " + MOST_CHARACTERS + " characters");
        return draft.content();
    }

    private static String user(String id) {
        check(id.matches("[A-Za-z0-9_-]{1,64}"), "a user id has 1 to 64 letters, digits, - or _");
        return id;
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

    @ExceptionHandler(PostStore.NotTheAuthor.class)
    ProblemDetail forbidden(PostStore.NotTheAuthor e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "only its author may edit a post");
    }

    @ExceptionHandler(PostStore.TooBusy.class)
    ProblemDetail tooBusy(PostStore.TooBusy e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "too many feeds are being built");
    }

    @ExceptionHandler(NotPublished.class)
    ProblemDetail notPublished(NotPublished e) {
        log.warn("a post was saved, but did not get to its followers", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "the post could not be sent out");
    }
}
