package com.engineeringwithspringboot.newsaggregator.feed.cache;

import com.engineeringwithspringboot.newsaggregator.feed.FeedProperties;
import com.engineeringwithspringboot.newsaggregator.feed.article.ArticleView;
import io.lettuce.core.KeyValue;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.codec.StringCodec;
import io.lettuce.core.output.ValueListOutput;
import io.lettuce.core.protocol.CommandArgs;
import io.lettuce.core.protocol.CommandType;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * A region's feed in Redis: a sorted set whose members all have score 0 and sort by their text,
 * {@code <published at, epoch ms, 13 digits>|<article id>}, so newest-first is reverse lexicographic order and a
 * page after a cursor is {@code ZRANGE key (cursor - BYLEX REV LIMIT 0 n}: the same (published_at, id) keyset as
 * Postgres, exact even when articles share a second. A score-only cursor would skip or repeat ties (equal scores
 * sort by member). The articles themselves are JSON in a hash next to it. Capped at {@code feed.cache-size}; a
 * flag says when older articles were trimmed away, so a reader knows to go on in Postgres.
 */
@Component
public class FeedCache {

    /** The keys of one cached feed: the sorted set, the articles, the "trimmed" flag, and each id's member. */
    public record Keys(String feed, String items, String trimmed, String members) {
    }

    /**
     * A page read from the cache. {@code complete} is false if an article listed in the set wasn't in the hash, or
     * had moved: then {@code articles} is partial and must not be served (CachedPages reads the page from Postgres).
     */
    public record Cached(List<ArticleView> articles, boolean complete) {
    }

    /**
     * Adds or moves one article and trims the feed to its cap, atomically. A write older than what is there (by the
     * read model's {@code rev}) is ignored, so a redelivery or a replay can't bring back an old headline. The
     * article's current member is kept in a hash, so a corrected publication time moves it rather than adding a
     * second entry.
     */
    private static final String UPSERT = """
            local current = redis.call('HGET', KEYS[2], ARGV[2])
            if current then
              local ok, stored = pcall(cjson.decode, current)
              if ok and tonumber(stored['rev']) >= tonumber(ARGV[4]) then return -1 end
            end
            local previous = redis.call('HGET', KEYS[4], ARGV[2])
            if previous and previous ~= ARGV[1] then redis.call('ZREM', KEYS[1], previous) end
            redis.call('ZADD', KEYS[1], 0, ARGV[1])
            redis.call('HSET', KEYS[2], ARGV[2], ARGV[3])
            redis.call('HSET', KEYS[4], ARGV[2], ARGV[1])
            local extra = redis.call('ZCARD', KEYS[1]) - tonumber(ARGV[5])
            if extra > 0 then
              local oldest = redis.call('ZRANGE', KEYS[1], 0, extra - 1)
              redis.call('ZREMRANGEBYRANK', KEYS[1], 0, extra - 1)
              for _, member in ipairs(oldest) do
                local id = string.sub(member, 15)
                redis.call('HDEL', KEYS[2], id)
                redis.call('HDEL', KEYS[4], id)
              end
              redis.call('SET', KEYS[3], '1')
            end
            return extra""";

    /**
     * Replaces a cached feed with a list of articles, all expiring after ARGV[1] seconds (the ttl ❌ option). One
     * script: atomic, and no other command can land in the middle of it.
     */
    private static final String LOAD = """
            redis.call('DEL', KEYS[1], KEYS[2], KEYS[3], KEYS[4])
            for i = 3, #ARGV, 3 do
              redis.call('ZADD', KEYS[1], 0, ARGV[i])
              redis.call('HSET', KEYS[2], ARGV[i + 1], ARGV[i + 2])
            end
            if ARGV[2] == '1' then redis.call('SET', KEYS[3], '1', 'EX', ARGV[1]) end
            redis.call('EXPIRE', KEYS[1], ARGV[1])
            redis.call('EXPIRE', KEYS[2], ARGV[1])
            return 1""";

    private final RedisCommands<String, String> redis;
    private final JsonMapper json;
    private final String prefix;
    private final int cap;

    FeedCache(StatefulRedisConnection<String, String> connection, JsonMapper json, FeedProperties properties) {
        this.redis = connection.sync();
        this.json = json;
        this.prefix = properties.redis().prefix() == null ? "" : properties.redis().prefix();
        this.cap = properties.cacheSize();
    }

    /** The precomputed feed of a region (episode 3, kept current by the consumer). */
    public Keys precomputed(String region) {
        return keys("feed:" + region);
    }

    /** The cache-aside copy of a region's feed (episode 3's ❌ ttl option). */
    public Keys ttl(String region) {
        return keys("ttl:" + region);
    }

    private Keys keys(String base) {
        return new Keys(prefix + base, prefix + base + ":items", prefix + base + ":trimmed",
                prefix + base + ":members");
    }

    /** The member an article sorts by. */
    public static String member(Instant publishedAt, UUID id) {
        return String.format("%013d|%s", publishedAt.toEpochMilli(), id);
    }

    public void upsert(Keys keys, ArticleView article) {
        redis.eval(UPSERT, ScriptOutputType.INTEGER, all(keys), member(article.publishedAt(), article.id()),
                article.id().toString(), json.writeValueAsString(article), String.valueOf(article.rev()),
                String.valueOf(cap));
    }

    /**
     * Up to {@code limit} articles after {@code afterMember} (null: from the newest), newest first. Two commands:
     * with replica reads they may go to different replicas, one a little behind the other, and an article may be
     * corrected between them. If an article in the set is missing from the hash, or the hash holds it with another
     * publication time than the member listed (it moved), the page is reported incomplete.
     */
    public Cached page(Keys keys, int limit, String afterMember) {
        var args = new CommandArgs<>(StringCodec.UTF8).addKey(keys.feed())
                .add(afterMember == null ? "+" : "(" + afterMember).add("-")
                .add("BYLEX").add("REV").add("LIMIT").add(0).add(limit);
        List<String> members = redis.dispatch(CommandType.ZRANGE, new ValueListOutput<>(StringCodec.UTF8), args);
        if (members.isEmpty()) {
            return new Cached(List.of(), true);
        }
        var ids = members.stream().map(m -> m.substring(14)).toArray(String[]::new);
        var articles = new ArrayList<ArticleView>(ids.length);
        boolean complete = true;
        var entries = redis.hmget(keys.items(), ids);
        for (int i = 0; i < entries.size(); i++) {
            KeyValue<String, String> entry = entries.get(i);
            if (!entry.hasValue()) {
                complete = false;
                continue;
            }
            var article = json.readValue(entry.getValue(), ArticleView.class);
            complete &= member(article.publishedAt(), article.id()).equals(members.get(i));
            articles.add(article);
        }
        return new Cached(articles, complete);
    }

    /** Whether older articles than the cache holds exist (they were trimmed, or never loaded). */
    public boolean trimmed(Keys keys) {
        return redis.exists(keys.trimmed()) == 1;
    }

    public boolean exists(Keys keys) {
        return redis.exists(keys.feed()) == 1;
    }

    /** How many articles a cached feed holds. */
    public long size(Keys keys) {
        return redis.zcard(keys.feed());
    }

    /** Replaces a cached feed with {@code articles}, all expiring after {@code ttl} (the ttl ❌ option). */
    public void load(Keys keys, List<ArticleView> articles, boolean more, Duration ttl) {
        var args = new ArrayList<String>(2 + 3 * articles.size());
        args.add(String.valueOf(ttl.toSeconds()));
        args.add(more ? "1" : "0");
        for (var article : articles) {
            args.add(member(article.publishedAt(), article.id()));
            args.add(article.id().toString());
            args.add(json.writeValueAsString(article));
        }
        redis.eval(LOAD, ScriptOutputType.INTEGER, all(keys), args.toArray(String[]::new));
    }

    private static String[] all(Keys keys) {
        return new String[] {keys.feed(), keys.items(), keys.trimmed(), keys.members()};
    }
}
