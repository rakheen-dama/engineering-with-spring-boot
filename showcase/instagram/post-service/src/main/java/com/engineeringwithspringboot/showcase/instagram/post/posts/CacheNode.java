package com.engineeringwithspringboot.showcase.instagram.post.posts;

import com.engineeringwithspringboot.showcase.instagram.post.support.OutageLog;
import io.lettuce.core.KeyValue;
import io.lettuce.core.LettuceFutures;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisException;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.StringCodec;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.slf4j.LoggerFactory;

/**
 * One of the Redis servers. It is only a cache: one that doesn't answer is a miss, not an error. After a failure its connection is given up
 * and nobody asks it, until {@link #connect}, called every second, has a new one. So no reader ever waits for a connection.
 */
final class CacheNode {

    /** For the whole of it, a name that has to be looked up and the handshake included. Nobody waits for it but the job. */
    static final Duration CONNECTING = Duration.ofSeconds(2);

    private final RedisClient client;
    private final RedisURI address;
    private final Duration timeout;
    private final OutageLog log;
    private volatile StatefulRedisConnection<String, String> connection;

    /**
     * @param address its timeout is the handshake's, which takes a cold JVM longer than a command may: {@link #CONNECTING}
     * @param timeout for one command
     */
    CacheNode(RedisClient client, RedisURI address, Duration timeout) {
        this.client = client;
        this.address = address;
        this.timeout = timeout;
        this.log = new OutageLog(LoggerFactory.getLogger(CacheNode.class), "Redis at " + address.getHost() + ":" + address.getPort());
    }

    /** Those it has, as text. Empty: it didn't answer. */
    Optional<List<String>> get(List<String> keys) {
        return ask(redis -> redis.sync().mget(keys.toArray(String[]::new)).stream().filter(KeyValue::hasValue).map(KeyValue::getValue).toList());
    }

    void put(Map<String, String> values, Duration expiry) {
        ask(redis -> {
            var sent = values.entrySet().stream().map(value -> redis.async().set(value.getKey(), value.getValue(), SetArgs.Builder.px(expiry))).toList();
            if (!LettuceFutures.awaitAll(timeout, sent.toArray(RedisFuture[]::new))) {
                throw new RedisException("no answer in " + timeout.toMillis() + " ms");
            }
            return true;
        });
    }

    private <T> Optional<T> ask(Function<StatefulRedisConnection<String, String>, T> question) {
        var redis = connection;
        if (redis == null) {
            return Optional.empty();
        }
        try {
            var answer = Optional.of(question.apply(redis));
            log.answered();
            return answer;
        } catch (RedisException e) {
            lose(redis, e);
            return Optional.empty();
        }
    }

    private synchronized void lose(StatefulRedisConnection<String, String> lost, RedisException why) {
        if (connection == lost) {                          // else somebody else has noticed
            connection = null;
            log.failed(why);
            lost.closeAsync();
        }
    }

    /** Nothing to do while there is one. */
    void connect() {
        if (connection != null) {
            log.answered();                                // it has answered since the last failure, or there would be none
            return;
        }
        var connecting = client.connectAsync(StringCodec.UTF8, address);
        try {
            var fresh = connecting.get(CONNECTING.toMillis(), TimeUnit.MILLISECONDS);
            fresh.setTimeout(timeout);
            connection = fresh;
            log.answered();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            connecting.thenAccept(StatefulRedisConnection::closeAsync);           // should it still come
            log.failed(e);
        }
    }
}
