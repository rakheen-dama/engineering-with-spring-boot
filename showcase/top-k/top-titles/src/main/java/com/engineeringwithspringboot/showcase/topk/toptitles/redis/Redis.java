package com.engineeringwithspringboot.showcase.topk.toptitles.redis;

import com.engineeringwithspringboot.showcase.topk.toptitles.TitlesProperties;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.OutageLog;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.lettuce.core.LettuceFutures;
import io.lettuce.core.RedisChannelHandler;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisCommandTimeoutException;
import io.lettuce.core.RedisConnectionStateListener;
import io.lettuce.core.RedisException;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.RedisURI;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.Transports;
import io.netty.channel.socket.SocketChannel;
import io.netty.resolver.dns.DefaultDnsCache;
import io.netty.resolver.dns.DnsAddressResolverGroup;
import io.netty.resolver.dns.DnsNameResolverBuilder;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The one connection to Redis. The service starts without it. A connection on which an answer failed or was late is never
 * used again: nobody else waits for it, and a new one is tried every second. Lettuce would reconnect by itself, but with
 * pauses of up to 30 s, and it would send again what the old connection still had, to a Redis that may have lost its memory.
 *
 * <p>A command that failed may still have been carried out, even later.
 */
@Component
public class Redis implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(Redis.class);
    private static final int REMEMBER_ADDRESS = 1;                        // s; Docker's DNS says 10 minutes
    private static final long QUIET_AFTER_REFUSAL = TimeUnit.MINUTES.toNanos(1);

    /** No answer, or a refusal (it has no memory left, say). Whether the command was carried out isn't known. */
    public static final class Away extends RuntimeException {
        public Away(String why) {
            super("Redis: " + why, null, false, false);
        }
    }

    private final ClientResources resources;
    private final RedisClient client;
    private final AtomicReference<StatefulRedisConnection<String, String>> current = new AtomicReference<>();
    private final AtomicBoolean trying = new AtomicBoolean();
    private final Duration timeout;
    private final OutageLog outages = new OutageLog(log, "Redis");
    private final AtomicLong lastRefusal = new AtomicLong(System.nanoTime() - QUIET_AFTER_REFUSAL - 1);

    Redis(TitlesProperties properties) {
        var redis = properties.redis();
        timeout = redis.timeout();
        resources = ClientResources.builder()
                .addressResolverGroup(new DnsAddressResolverGroup(new DnsNameResolverBuilder()
                        .datagramChannelType(Transports.datagramChannelClass())
                        .socketChannelType(Transports.socketChannelClass().asSubclass(SocketChannel.class))
                        .queryTimeoutMillis(redis.timeout().toMillis())
                        .resolveCache(new DefaultDnsCache(0, REMEMBER_ADDRESS, REMEMBER_ADDRESS))))
                .build();
        client = RedisClient.create(resources, RedisURI.builder().withHost(redis.host()).withPort(redis.port()).withSsl(redis.tls())
                .withAuthentication(redis.username(), redis.password().toCharArray()).withTimeout(redis.timeout()).build());
        client.setOptions(ClientOptions.builder().autoReconnect(false).disconnectedBehavior(DisconnectedBehavior.REJECT_COMMANDS)
                .socketOptions(SocketOptions.builder().connectTimeout(redis.timeout()).build()).build());
        client.addListener(new RedisConnectionStateListener() {
            @Override
            public void onRedisDisconnected(RedisChannelHandler<?, ?> connection) {
                lose(connection, new Away("connection lost"));
            }
        });
    }

    /** Tries, if nobody is connected and nobody is trying. */
    @Scheduled(fixedRateString = "${titles.redis.reconnect-every}")
    void connect() {
        if (current.get() != null || !trying.compareAndSet(false, true)) {
            return;
        }
        try {
            var connection = client.connect();
            current.set(connection);
            if (connection.isOpen()) {
                outages.answered();
            } else {
                lose(connection, new Away("connection lost"));               // before the listener could know it
            }
        } catch (RedisException e) {
            outages.failed(e);
        } finally {
            trying.set(false);
        }
    }

    /** Runs a script; every script here answers 1 if it did what it is for, else 0. Throws {@link Away}, at once while nobody is connected. */
    public boolean run(Script script, List<String> keys, String... arguments) {
        return this.<Long>ask(redis -> redis.eval(script.text(), ScriptOutputType.INTEGER, keys.toArray(String[]::new), arguments)) == 1;
    }

    /** This field of each hash, asked for together; null where there is none. */
    public List<String> fields(List<String> keys, String field) {
        return with(connection -> {
            var redis = connection.async();
            List<RedisFuture<String>> answers = keys.stream().map(key -> redis.hget(key, field)).toList();
            if (!LettuceFutures.awaitAll(timeout, answers.toArray(RedisFuture[]::new))) {
                throw new RedisCommandTimeoutException("no answer within " + timeout.toMillis() + " ms");
            }
            return answers.stream().map(answer -> answer.toCompletableFuture().join()).toList();
        });
    }

    public <T> T ask(Function<RedisCommands<String, String>, T> question) {
        return with(connection -> question.apply(connection.sync()));
    }

    private <T> T with(Function<StatefulRedisConnection<String, String>, T> question) {
        var connection = current.get();
        if (connection == null) {
            throw new Away("not connected");
        }
        try {
            return question.apply(connection);
        } catch (RedisCommandExecutionException e) {                         // it answers, so there is no reason to stop asking
            refused(e);
            throw new Away("refused");
        } catch (RedisException | CancellationException e) {
            lose(connection, e);
            throw new Away(e.getClass().getSimpleName());
        }
    }

    private void lose(Object connection, Throwable why) {
        var now = current.get();
        if (now != null && now == connection && current.compareAndSet(now, null)) {
            outages.failed(why);
            now.closeAsync();
        }
    }

    private void refused(RedisCommandExecutionException e) {
        long now = System.nanoTime(), last = lastRefusal.get();
        if (now - last > QUIET_AFTER_REFUSAL && lastRefusal.compareAndSet(last, now)) {
            log.warn("Redis refused a command ({})", e.getMessage());
        }
    }

    @Override
    public void destroy() {
        current.set(null);
        client.shutdown(0, 2, TimeUnit.SECONDS);
        resources.shutdown(0, 2, TimeUnit.SECONDS);
    }
}
