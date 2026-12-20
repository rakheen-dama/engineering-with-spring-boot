package com.engineeringwithspringboot.newsfeed.posts.cache;

import com.engineeringwithspringboot.newsfeed.posts.Post;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.KeyValue;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SetArgs;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * One Redis. It is only a cache, so a node that doesn't answer is a miss, not an error, and isn't asked again for a
 * moment: otherwise each of its readers would wait for the timeout.
 */
class CacheNode implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(CacheNode.class);

    private final URI uri;
    private final RedisClient client;
    private final String prefix;
    private final Duration expiry;
    private final Duration retryAfter;
    private final JsonMapper json;
    private StatefulRedisConnection<String, String> connection;
    private volatile long askAgainAt = System.nanoTime();

    CacheNode(URI uri, String prefix, Duration timeout, Duration retryAfter, Duration expiry, JsonMapper json) {
        this.uri = uri;
        this.prefix = prefix;
        this.expiry = expiry;
        this.retryAfter = retryAfter;
        this.json = json;
        var redis = RedisURI.create(uri);
        redis.setTimeout(timeout);
        this.client = RedisClient.create(redis);
        client.setOptions(ClientOptions.builder()
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .socketOptions(SocketOptions.builder().connectTimeout(timeout).build()).build());
    }

    List<Post> get(List<String> ids) {
        return attempt("read", () -> connection().sync().mget(ids.stream().map(this::key).toArray(String[]::new)).stream()
                .filter(KeyValue::hasValue).map(v -> json.readValue(v.getValue(), Post.class)).toList(), List.of());
    }

    void put(List<Post> posts) {
        attempt("fill", () -> {
            for (var post : posts) {
                connection().sync().set(key(post.postId()), json.writeValueAsString(post),
                        SetArgs.Builder.px(expiry.toMillis()));
            }
            return null;
        }, null);
    }

    /** Tried even if the node was slow a moment ago (if there is a connection): a copy left behind is wrong until it expires. */
    void remove(String postId) {
        try {
            connection().sync().del(key(postId));
        } catch (RedisException e) {
            log.warn("{} may show the old text of {} for up to {}: {}", uri, postId, expiry, e.toString());
        }
    }

    private <T> T attempt(String what, Supplier<T> command, T otherwise) {
        if (leftAlone()) {
            return otherwise;
        }
        try {
            return command.get();
        } catch (RedisException e) {
            if (!leftAlone()) {
                leaveAlone();
            }
            log.warn("cache {} failed on {}, going without it for {}: {}", what, uri, retryAfter, e.toString());
            return otherwise;
        }
    }

    private boolean leftAlone() {
        return System.nanoTime() - askAgainAt < 0;
    }

    /**
     * Connected on first use, so that post-service starts, and serves, without its caches. Whoever waited here while
     * another reader found out that the node is down doesn't try it once more.
     */
    private synchronized StatefulRedisConnection<String, String> connection() {
        if (connection == null) {
            if (leftAlone()) {
                throw new RedisConnectionException("not reachable a moment ago");
            }
            try {
                connection = client.connect();
            } catch (RedisException e) {
                leaveAlone();
                throw e;
            }
        }
        return connection;
    }

    private void leaveAlone() {
        askAgainAt = System.nanoTime() + retryAfter.toNanos();
    }

    private String key(String postId) {
        return prefix + postId;
    }

    @Override
    public void close() {
        client.shutdown(Duration.ZERO, Duration.ofSeconds(1));
    }
}
