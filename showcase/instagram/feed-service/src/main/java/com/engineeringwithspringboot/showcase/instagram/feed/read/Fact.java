package com.engineeringwithspringboot.showcase.instagram.feed.read;

import com.engineeringwithspringboot.showcase.instagram.feed.feeds.FanOuts.Copies;
import com.engineeringwithspringboot.showcase.instagram.feed.neighbours.Posts.Cache;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Away;
import io.swagger.v3.oas.annotations.media.Schema;

/** What the backend did, ready to show (contracts/README.md, "Facts"). */
@Schema(requiredProperties = {"key", "text"})
record Fact(String key, String text) {

    static Fact stored(int entries, int popularAccounts) {
        return new Fact("feed-stored", "Stored feed: " + count(entries, "entry", "entries") + " read, "
                + count(popularAccounts, "popular account", "popular accounts") + " asked");
    }

    static Fact built(int accounts) {
        return new Fact("feed-built", "Built on the spot from " + count(accounts, "account", "accounts") + ": the stored feed ended here");
    }

    static Fact firstVisit(int posts) {
        return new Fact("feed-first-visit", "First visit in a while: " + count(posts, "post", "posts") + " put into your feed");
    }

    static Fact partial(Away why, Missing what) {
        return new Fact("feed-partial", why.getMessage() + ": " + switch (what) {
            case POPULAR_ACCOUNTS -> "popular accounts";
            case OLDER_POSTS -> "older posts";
        } + " may be missing");
    }

    static Fact cache(Cache cache) {
        return new Fact("cache", cache.node() == null ? "No cache: " + count(cache.loaded(), "post", "posts") + " from DynamoDB"
                : "Cache server " + cache.node() + " of 3: " + count(cache.hits(), "post", "posts") + " found, " + cache.loaded() + " from DynamoDB");
    }

    static Fact copied(Copies copies) {
        return new Fact("copied", copies.popular() ? "Popular account: copied to nobody, fetched on reading"
                : "Copied to " + count(copies.copies(), "feed", "feeds"));
    }

    private static String count(long n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }
}
