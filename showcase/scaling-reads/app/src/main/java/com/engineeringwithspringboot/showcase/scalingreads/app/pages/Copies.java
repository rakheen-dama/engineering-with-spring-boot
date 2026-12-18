package com.engineeringwithspringboot.showcase.scalingreads.app.pages;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.scalingreads.app.ThistlewickProperties;
import io.lettuce.core.LettuceFutures;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.cluster.api.async.RedisClusterAsyncCommands;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * The finished pages in Redis: {@value #COUNT} equal copies of each, so that one product everybody reads isn't one key
 * everybody reads. A copy is a small hash, {@code product:{id}:{copy}}: {@code v}, the version, and {@value #FIELD}, the
 * page as JSON. A copy with a version but no page is a <b>mark</b>: "there is a version 8, anything older is worthless".
 *
 * <p>The version is in the value and not in the key's name. A reader would otherwise have to ask for the current version
 * first, and that answer would again be one key everybody reads.
 *
 * <p>All writing goes through one script, which holds two rules. <b>A copy never goes back to a lower version.</b> And <b>a
 * page is stored within {@link #REBUILD} of the moment its rebuild began, or not at all</b>, by Redis's clock for both. A
 * mark that would refuse the page was made after that moment, and lives far longer than that; so it is still there.
 * Whatever stood still in between, the instance or Redis itself, can't bring back a page whose mark has expired.
 *
 * <p>No command here touches two keys, so this works the same on a Redis Cluster, where the copies land on different nodes.
 */
@Component
public class Copies {

    /**
     * A constant of the code, not a setting: instances that disagree would leave copies unmarked. Raising it takes two
     * releases: one that marks more, then one that reads more.
     */
    public static final int COUNT = 8;

    /** The page's format. A release with another one uses another field ({@code view2}) of the same key. */
    static final String FIELD = "view1";

    /** The longest a rebuild may take, and how long it keeps its turn: 1 s for a turn, 1 s for a connection, 3 s for Postgres. */
    static final Duration REBUILD = Duration.ofSeconds(6);

    /** What {@link #store} returns when the rebuild took too long: no copy, or not every one, has the page. */
    static final long TOO_LATE = -1;

    /**
     * {@code ARGV}: version, field and page (both empty: a mark), time to live in ms, and for a page the time in ms after
     * which it is too late to store it. Answers with the key and the version that is there now, so that nobody can take it
     * for the answer about another copy.
     */
    private static final byte[] WRITE = """
            #!lua
            local function say(version) return KEYS[1] .. ' ' .. version end
            if ARGV[5] ~= '' then
              local now = redis.call('TIME')
              if now[1] * 1000 + now[2] / 1000 > tonumber(ARGV[5]) then return say('-1') end
            end
            local held = tonumber(redis.call('HGET', KEYS[1], 'v') or '0')
            local version = tonumber(ARGV[1])
            if held > version then return say(redis.call('HGET', KEYS[1], 'v')) end
            if held < version then
              redis.call('DEL', KEYS[1])
            elseif ARGV[2] == '' then
              return say(ARGV[1])
            end
            redis.call('HSET', KEYS[1], 'v', ARGV[1])
            if ARGV[2] ~= '' then redis.call('HSET', KEYS[1], ARGV[2], ARGV[3]) end
            redis.call('PEXPIRE', KEYS[1], ARGV[4])
            return say(ARGV[1])
            """.getBytes(UTF_8);

    private static final RedisScript<Long> GIVE_BACK = new DefaultRedisScript<>("""
            #!lua
            if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end
            return 0
            """, Long.class);

    private static final double SPREAD = 0.1;

    /** What a copy holds. {@code page} is null for a mark. */
    public record Copy(long version, ProductPage page) {
    }

    /** A copy as the Behind the scenes screens show it; {@code version} 0: nothing there. */
    public record Held(int copy, long version, ProductPage page, long secondsLeft) {
    }

    private final StringRedisTemplate redis;
    private final RedisGate gate;
    private final JsonMapper json;
    private final long ttl;
    private final Duration timeout;

    public Copies(StringRedisTemplate redis, RedisGate gate, JsonMapper json, ThistlewickProperties properties,
                  @Value("${spring.data.redis.timeout}") Duration timeout) {
        this.redis = redis;
        this.gate = gate;
        this.json = json;
        this.ttl = properties.cacheTtl().toMillis();
        this.timeout = timeout;
        if (shortest(properties.cacheTtl()) < 4 * REBUILD.toMillis()) {
            throw new IllegalStateException("marks have to live far longer than a rebuild may take: CACHE_TTL is "
                    + properties.cacheTtl());
        }
    }

    private static long shortest(Duration ttl) {
        return Math.round(ttl.toMillis() * (1 - SPREAD));
    }

    static int any() {
        return 1 + ThreadLocalRandom.current().nextInt(COUNT);
    }

    /** One command on one key. Null: nothing there. */
    Copy read(long product, int copy) {
        return gate.ask(() -> {
            var fields = redis.<String, String>opsForHash().multiGet(key(product, copy), List.of("v", FIELD));
            if (fields.get(0) == null) {
                return null;
            }
            var page = page(fields.get(1));
            if (page != null && page.id() != product) {
                throw new RedisGate.MixedUp("asked for product " + product + ", got product " + page.id());
            }
            return new Copy(Long.parseLong(fields.get(0)), page);
        });
    }

    /**
     * The time by Redis's clock, in ms: when a rebuild begins. To be asked <em>before</em> Postgres is: every change that the
     * page doesn't show is then marked after it.
     */
    long now() {
        return gate.ask(() -> redis.execute((RedisCallback<Long>) c -> c.serverCommands().time(TimeUnit.MILLISECONDS)));
    }

    /**
     * Stores the page in every copy that doesn't know a newer version, unless the rebuild has taken too long. Not if Redis was lost since {@code losses} was
     * read ({@link RedisGate.Away}): it may have restarted, and the mark that would refuse an old page is gone then too.
     *
     * @param began {@link #now()} before Postgres was asked for this page
     * @return the highest version any copy has now: the page's own if every copy took it; or {@link #TOO_LATE}
     */
    public long store(ProductPage page, long began, long losses) {
        var text = json.writeValueAsString(page);
        gate.mustBeUnchangedSince(losses);          // the last thing before it is sent
        return writeAll(page.id(), page.version(), FIELD, text, Long.toString(began + REBUILD.toMillis()));
    }

    /**
     * Makes every copy older than {@code version} worthless. When this returns, no reader that asks from now on is given
     * an older page. If Redis doesn't answer it throws {@link RedisGate.Away}, and any number of copies may be marked. While
     * the gate is closed nothing is sent at all.
     */
    public void mark(long product, long version) {
        gate.mustTakeMarks();
        writeAll(product, version, "", "", "");
    }

    private long writeAll(long product, long version, String field, String page, String until) {
        // One length of life for all 8, so that they go together and one rebuild replaces them all; another one for the
        // next product, so that pages cached in the same second don't all expire in the same second.
        var life = Math.round(ttl * ThreadLocalRandom.current().nextDouble(1 - SPREAD, 1 + SPREAD));
        var now = gate.ask(() -> redis.execute((RedisCallback<List<Long>>) connection -> {
            @SuppressWarnings("unchecked")
            var commands = (RedisClusterAsyncCommands<byte[], byte[]>) connection.getNativeConnection();
            var sent = new ArrayList<RedisFuture<byte[]>>(COUNT);
            for (int copy = 1; copy <= COUNT; copy++) {                  // all sent before the first is waited for
                sent.add(commands.eval(WRITE, ScriptOutputType.VALUE, new byte[][] {bytes(key(product, copy))},
                        bytes(Long.toString(version)), bytes(field), bytes(page), bytes(Long.toString(life)),
                        bytes(until)));
            }
            if (!LettuceFutures.awaitAll(timeout, sent.toArray(RedisFuture<?>[]::new))) {
                throw new QueryTimeoutException("Redis took longer than " + timeout);
            }
            return IntStream.rangeClosed(1, COUNT).mapToObj(copy ->
                    versionIn(new String(sent.get(copy - 1).toCompletableFuture().join(), UTF_8), key(product, copy))).toList();
        }));
        return now.contains(TOO_LATE) ? TOO_LATE : Collections.max(now);
    }

    /** {@code product:42:5 8}: what the script says about one copy, if it is this one. */
    static long versionIn(String answer, String key) {
        if (!answer.startsWith(key + " ")) {
            throw new RedisGate.MixedUp("wrote to " + key + ", got an answer about " + answer);
        }
        return Long.parseLong(answer.substring(key.length() + 1));
    }

    /** One instance at a time rebuilds a product. Saves work, nothing more: what may be stored is up to the version. */
    boolean takeTurn(long product, String token) {
        return Boolean.TRUE.equals(gate.ask(() -> redis.opsForValue().setIfAbsent(turnKey(product), token, REBUILD)));
    }

    void giveBack(long product, String token) {
        gate.ask(() -> redis.execute(GIVE_BACK, List.of(turnKey(product)), token));
    }

    /** Puts the connection away, with everything that is still on its way on it. The next question opens a new one. */
    public void newConnection() {
        ((LettuceConnectionFactory) redis.getRequiredConnectionFactory()).resetConnection();
    }

    public boolean answers() {
        return "PONG".equals(gate.ask(() -> redis.execute((RedisCallback<String>) c -> c.commands().ping())));
    }

    /** Every copy, for people to look at. Asked with another command than readers use, who are counted by theirs. */
    public List<Held> all(long product) {
        return IntStream.rangeClosed(1, COUNT).mapToObj(copy -> {
            var there = gate.ask(() -> redis.<String, String>opsForHash().entries(key(product, copy)));
            var left = gate.ask(() -> redis.getExpire(key(product, copy)));
            return there.isEmpty() ? new Held(copy, 0, null, 0)
                    : new Held(copy, Long.parseLong(there.get("v")), page(there.get(FIELD)), Math.max(0, left));
        }).toList();
    }

    /** A page that can't be read counts as none: the next rebuild replaces it. */
    private ProductPage page(String text) {
        try {
            return text == null ? null : json.readValue(text, ProductPage.class);
        } catch (JacksonException e) {
            return null;
        }
    }

    public static String key(long product, int copy) {
        return "product:" + product + ":" + copy;
    }

    static String turnKey(long product) {
        return "product:" + product + ":rebuild";
    }

    private static byte[] bytes(String text) {
        return text.getBytes(UTF_8);
    }
}
