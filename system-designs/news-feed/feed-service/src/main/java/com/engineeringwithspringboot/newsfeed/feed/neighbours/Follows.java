package com.engineeringwithspringboot.newsfeed.feed.neighbours;

import java.util.ArrayList;
import java.util.List;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;

/** follow-service, as feed-service sees it ({@code contracts/openapi/follow-service.yaml}). */
public class Follows {

    public record Account(String userId, long followers, boolean celebrity) {
    }

    /** {@code next}: pass it as {@code after}; null after the last page. */
    public record Page(List<String> userIds, String next) {
    }

    private static final ParameterizedTypeReference<List<String>> IDS = new ParameterizedTypeReference<>() { };
    private static final int MOST = 1_000;

    private final RestClient optional;
    private final RestClient bulk;

    Follows(RestClient optional, RestClient bulk) {
        this.optional = optional;
        this.bulk = bulk;
    }

    public List<String> celebritiesFollowedBy(String userId) {
        return optional.get().uri("/internal/users/{user}/followed-celebrities", userId).retrieve().body(IDS);
    }

    public Account account(String userId) {
        return bulk.get().uri("/internal/users/{user}", userId).retrieve().body(Account.class);
    }

    public Page followers(String userId, String after, int limit) {
        return page(bulk, "followers", userId, after, limit);
    }

    /**
     * Everybody {@code userId} follows, however many requests that takes. A reader is waiting, so each has the short
     * timeout: if follow-service hangs, they get what is stored (episode 11).
     */
    public List<String> followees(String userId) {
        var all = new ArrayList<String>();
        String after = null;
        do {
            var page = page(optional, "followees", userId, after, MOST);
            all.addAll(page.userIds());
            after = page.next();
        } while (after != null);
        return all;
    }

    private static Page page(RestClient client, String direction, String userId, String after, int limit) {
        return client.get().uri(u -> {
            u.path("/internal/users/{user}/{direction}").queryParam("limit", limit);
            if (after != null) {
                u.queryParam("after", after);
            }
            return u.build(userId, direction);
        }).retrieve().body(Page.class);
    }
}
