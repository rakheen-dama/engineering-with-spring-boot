package com.engineeringwithspringboot.showcase.instagram.feed.neighbours;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.engineeringwithspringboot.showcase.instagram.feed.FeedProperties;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Away;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** follow-service (contracts/openapi/internal-api.yaml). Without its answer: {@link Away}. */
@Component
public class Follows {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Account(String personId, long followers, boolean popular) {
    }

    /** @param next pass it as {@code after}; null after the last page */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Page(List<String> personIds, String next) {
    }

    /** @param popular the author */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Standing(boolean follows, boolean popular) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record PersonIds(List<String> personIds) {
    }

    private static final Duration CONNECT = Duration.ofMillis(200);
    private static final Duration ANSWER = Duration.ofMillis(300);
    private static final int A_PAGE = 1_000;

    private final Peer peer;
    private final Peer.Line page;
    private final Peer.Line worker;

    Follows(FeedProperties properties, RestClient.Builder http) {
        this.peer = new Peer("follow-service", properties.follow(), http);
        this.page = peer.line(CONNECT, ANSWER);
        this.worker = peer.line(Duration.ofSeconds(1), Duration.ofSeconds(3));
    }

    // ── While somebody waits for a page ──

    public List<String> popularFollowedBy(String reader) {
        return peer.within(CONNECT.plus(ANSWER), () -> page.ask(http -> http.get().uri("/internal/people/{reader}/popular-following", reader)
                .retrieve().body(PersonIds.class)).personIds());
    }

    /** Everybody the reader follows, read consistently. */
    public List<String> followedBy(String reader) {
        var all = new ArrayList<String>();
        String after = null;
        do {
            var from = after;
            var some = peer.within(CONNECT.plus(ANSWER), () -> people(page, "following", reader, from, A_PAGE));
            all.addAll(some.personIds());
            after = some.next();
        } while (after != null);
        return all;
    }

    // ── For a worker ──

    /** Empty: nobody has this id. */
    public Optional<Account> account(String id) {
        try {
            return Optional.of(worker.ask(http -> http.get().uri("/internal/people/{id}", id).retrieve().body(Account.class)));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    public Page followers(String author, String after, int limit) {
        return people(worker, "followers", author, after, limit);
    }

    /** How things are between the two this moment, read consistently. */
    public Standing standing(String reader, String author) {
        return worker.ask(http -> http.get().uri("/internal/people/{reader}/following/{author}", reader, author).retrieve().body(Standing.class));
    }

    private static Page people(Peer.Line line, String direction, String person, String after, int limit) {
        return line.ask(http -> http.get().uri(u -> {
            u.path("/internal/people/{person}/{direction}").queryParam("limit", limit);
            if (after != null) {
                u.queryParam("after", after);
            }
            return u.build(person, direction);
        }).retrieve().body(Page.class));
    }
}
