package com.engineeringwithspringboot.newsfeed.feed.neighbours;

import com.engineeringwithspringboot.newsfeed.feed.PostRef;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;

/** post-service, as feed-service sees it ({@code contracts/openapi/post-service.yaml}). */
public class Posts {

    public record Post(String postId, String authorId, String content, Instant createdAt) {
    }

    private static final ParameterizedTypeReference<List<PostRef>> REFS = new ParameterizedTypeReference<>() { };
    private static final ParameterizedTypeReference<List<Post>> POSTS = new ParameterizedTypeReference<>() { };
    private static final int AUTHORS_PER_CALL = 1_000;

    private final RestClient optional;
    private final RestClient posts;
    private final RestClient bulk;

    Posts(RestClient optional, RestClient posts, RestClient bulk) {
        this.optional = optional;
        this.posts = posts;
        this.bulk = bulk;
    }

    /** With their text. A post that is gone is not in the answer. */
    public List<Post> byIds(List<String> ids) {
        return ids.isEmpty() ? List.of() : posts.post().uri("/internal/posts/batch").body(Map.of("postIds", ids))
                .retrieve().body(POSTS);
    }

    /** One author's posts, newest first: for a celebrity on the way to a page. */
    public List<PostRef> byAuthorForPage(String authorId, String before, int limit) {
        return byAuthor(optional, authorId, before, limit);
    }

    /** One author's posts, newest first: for a worker. */
    public List<PostRef> byAuthor(String authorId, String before, int limit) {
        return byAuthor(bulk, authorId, before, limit);
    }

    /** The newest posts of many authors together; post-service makes a query for each. */
    public List<PostRef> byAuthors(List<String> authorIds, String before, int limit) {
        var newest = new ArrayList<PostRef>();
        for (int from = 0; from < authorIds.size(); from += AUTHORS_PER_CALL) {
            var some = authorIds.subList(from, Math.min(from + AUTHORS_PER_CALL, authorIds.size()));
            newest.addAll(bulk.post().uri("/internal/authors/posts").body(new Authors(some, before, limit))
                    .retrieve().body(REFS));
        }
        return newest;
    }

    private record Authors(List<String> authorIds, String before, int limit) {
    }

    private static List<PostRef> byAuthor(RestClient client, String authorId, String before, int limit) {
        return client.get().uri(u -> {
            u.path("/internal/authors/{author}/posts").queryParam("limit", limit);
            if (before != null) {
                u.queryParam("before", before);
            }
            return u.build(authorId);
        }).retrieve().body(REFS);
    }
}
