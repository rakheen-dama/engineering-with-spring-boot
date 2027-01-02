package com.engineeringwithspringboot.showcase.instagram.feed.neighbours;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.engineeringwithspringboot.showcase.instagram.feed.FeedProperties;
import com.engineeringwithspringboot.showcase.instagram.feed.PostRef;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Away;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** post-service (contracts/openapi/internal-api.yaml). Without its answer: {@link Away}. */
@Component
public class Posts {

    /** @param cache where they came from */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Batch(List<Post> items, Cache cache) {
    }

    /** @param node null: no cache server was asked */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Cache(Integer node, int hits, int loaded) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Refs(List<PostRef> items) {
    }

    private record PostIds(List<String> postIds) {
    }

    private record Authors(List<String> authorIds, String before, int limit) {
    }

    private static final Duration CONNECT = Duration.ofMillis(200);
    private static final Duration POPULAR = Duration.ofMillis(300);
    private static final Duration THEMSELVES = Duration.ofSeconds(1);
    private static final Duration BUILDING = Duration.ofSeconds(3);
    private static final int AUTHORS_AT_ONCE = 1_000;

    private final Peer peer;
    private final Peer.Line popular;
    private final Peer.Line themselves;
    private final Peer.Line building;
    private final Peer.Line worker;

    Posts(FeedProperties properties, RestClient.Builder http) {
        this.peer = new Peer("post-service", properties.post(), http);
        this.popular = peer.line(CONNECT, POPULAR);
        this.themselves = peer.line(CONNECT, THEMSELVES);
        this.building = peer.line(CONNECT, BUILDING);
        this.worker = peer.line(Duration.ofSeconds(1), Duration.ofSeconds(3));
    }

    // ── While somebody waits for a page ──

    /** In no particular order; one that isn't there is left out. */
    public Batch byIds(List<String> ids) {
        return peer.within(CONNECT.plus(THEMSELVES), () -> themselves.ask(http -> http.post().uri("/internal/posts/batch")
                .contentType(MediaType.APPLICATION_JSON).body(new PostIds(ids)).retrieve().body(Batch.class)));
    }

    /** The newest posts of all these authors together. */
    public List<PostRef> newestOf(List<String> authors, String before, int limit) {
        return peer.within(CONNECT.plus(BUILDING), () -> {
            var found = new ArrayList<List<PostRef>>();
            for (int from = 0; from < authors.size(); from += AUTHORS_AT_ONCE) {
                var some = authors.subList(from, Math.min(from + AUTHORS_AT_ONCE, authors.size()));
                found.add(building.ask(http -> http.post().uri("/internal/authors/posts").contentType(MediaType.APPLICATION_JSON)
                        .body(new Authors(some, before, limit)).retrieve().body(Refs.class)).items());
            }
            return PostRef.newest(limit, found.stream());
        });
    }

    /** A popular author's, newest first. */
    public List<PostRef> ofPopular(String author, String before, int limit) {
        return peer.within(CONNECT.plus(POPULAR), () -> by(popular, author, before, limit));
    }

    /** All that is asked about popular accounts for one page takes no longer than one answer may. */
    public <T> T forPopular(Supplier<T> questions) {
        return peer.within(CONNECT.plus(POPULAR), questions);
    }

    // ── For a worker ──

    public List<PostRef> newestBy(String author, int limit) {
        return by(worker, author, null, limit);
    }

    private static List<PostRef> by(Peer.Line line, String author, String before, int limit) {
        return line.ask(http -> http.get().uri(u -> {
            u.path("/internal/authors/{author}/posts").queryParam("limit", limit);
            if (before != null) {
                u.queryParam("before", before);
            }
            return u.build(author);
        }).retrieve().body(Refs.class)).items();
    }
}
