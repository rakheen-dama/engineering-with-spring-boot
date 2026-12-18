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
import java.util.stream.IntStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.QueryTimeoutException;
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
 * <p>All writing goes through one script, and it holds the one rule: <b>a copy never goes back to a lower version</b>. No
 * command here touches two keys, so this works the same on a Redis Cluster, where the copies land on different nodes.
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

    static final Duration TURN = Duration.ofSeconds(6);   // longer than the longest rebuild after taking it: 4.2 s

    /** {@code ARGV}: version, field and page (both empty: a mark), time to live in ms. Returns the version now there. */
    private static final byte[] WRITE = """
            #!lua
            local held = tonumber(redis.call('HGET', KEYS[1], 'v') or '0')
            local version = tonumber(ARGV[1])
            if held > version then return held end
            if held < version then
              redis.call('DEL', KEYS[1])
            elseif ARGV[2] == '' then
              return held
            end
            redis.call('HSET', KEYS[1], 'v', ARGV[1])
            if ARGV[2] ~= '' then redis.call('HSET', KEYS[1], ARGV[2], ARGV[3]) end
            redis.call('PEXPIRE', KEYS[1], ARGV[4])
            return version
            """.getBytes(UTF_8);

    private static final RedisScript<Long> GIVE_BACK = new DefaultRedisScript<>("""
            #!lua
            if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end
            return 0
            """, Long.class);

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
    }

    static int any() {
        return 1 + ThreadLocalRandom.current().nextInt(COUNT);
    }

    /** One command on one key. Null: nothing there. */
    Copy read(long product, int copy) {
        var fields = gate.ask(() -> redis.<String, String>opsForHash().multiGet(key(product, copy), List.of("v", FIELD)));
        if (fields.get(0) == null) {
            return null;
        }
        return new Copy(Long.parseLong(fields.get(0)), page(fields.get(1)));
    }

    /**
     * Stores the page in every copy that doesn't know a newer version. Not if Redis was lost since {@code losses} was
     * read ({@link RedisGate.Away}): it may have restarted, and the mark that would refuse an old page is gone then too.
     *
     * @return the highest version any copy has now: the page's own if every copy took it
     */
    public long store(ProductPage page, long losses) {
        var text = json.writeValueAsString(page);
        gate.mustBeUnchangedSince(losses);          // the last thing before it is sent
        return writeAll(page.id(), page.version(), FIELD, text);
    }

    /**
     * Makes every copy older than {@code version} worthless. When this returns, no reader that asks from now on is given
     * an older page. If Redis doesn't answer it throws {@link RedisGate.Away}, and any number of copies may be marked.
     */
    public void mark(long product, long version) {
        writeAll(product, version, "", "");
    }


    private long writeAll(long product, long version, String field, String page) {
        // One length of life for all 8, so that they go together and one rebuild replaces them all; another one for the
        // next product, so that pages cached in the same second don't all expire in the same second.
        var life = Math.round(ttl * ThreadLocalRandom.current().nextDouble(0.9, 1.1));
        var now = gate.ask(() -> redis.execute((RedisCallback<List<Long>>) connection -> {
            @SuppressWarnings("unchecked")
            var commands = (RedisClusterAsyncCommands<byte[], byte[]>) connection.getNativeConnection();
            var sent = new ArrayList<RedisFuture<Long>>(COUNT);
            for (int copy = 1; copy <= COUNT; copy++) {                  // all sent before the first is waited for
                sent.add(commands.eval(WRITE, ScriptOutputType.INTEGER, new byte[][] {bytes(key(product, copy))},
                        bytes(Long.toString(version)), bytes(field), bytes(page), bytes(Long.toString(life))));
            }
            if (!LettuceFutures.awaitAll(timeout, sent.toArray(RedisFuture<?>[]::new))) {
                throw new QueryTimeoutException("Redis took longer than " + timeout);
            }
            return sent.stream().map(answer -> answer.toCompletableFuture().join()).toList();
        }));
        return Collections.max(now);
    }

    /** One instance at a time rebuilds a product. Saves work, nothing more: what may be stored is up to the version. */
    boolean takeTurn(long product, String token) {
        return Boolean.TRUE.equals(gate.ask(() -> redis.opsForValue().setIfAbsent(turnKey(product), token, TURN)));
    }

    void giveBack(long product, String token) {
        gate.ask(() -> redis.execute(GIVE_BACK, List.of(turnKey(product)), token));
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
