package com.engineeringwithspringboot.showcase.topk.toptitles.redis;

import com.engineeringwithspringboot.showcase.topk.toptitles.TitlesProperties;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.OutageLog;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.lettuce.core.RedisChannelHandler;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisConnectionStateListener;
import io.lettuce.core.RedisException;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.RedisURI;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.NettyCustomizer;
import io.lettuce.core.resource.Transports;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.socket.SocketChannel;
import io.netty.resolver.dns.DefaultDnsCache;
import io.netty.resolver.dns.DnsAddressResolverGroup;
import io.netty.resolver.dns.DnsNameResolverBuilder;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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
 * The one connection to Redis, which everybody shares. The service starts without it. A connection that broke, or on which
 * nothing at all was heard for as long as an answer may take, is never used again: nobody else waits for it, and a new one is
 * tried every second. One late answer among others is only its own caller's trouble. Lettuce would reconnect by itself, but with
 * pauses of up to 30 s, and it would send again what the old connection still had, to a Redis that may have lost its memory.
 *
 * <p>A command that failed may still have been carried out, even later.
 */
@Component
public class Redis implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(Redis.class);
    private static final int REMEMBER_ADDRESS = 1;                        // s; Docker's DNS says 10 minutes
    /**
     * The last part of the time for an answer. It begins when somebody looks, not when the question was asked: if this process
     * itself stood still, the answer may have come and only has to be taken in.
     */
    private static final Duration LAST_LOOK = Duration.ofMillis(100);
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
    private volatile long heardAt = System.nanoTime();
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
                .nettyCustomizer(new NettyCustomizer() {
                    @Override
                    public void afterChannelInitialized(Channel channel) {
                        channel.pipeline().addFirst(new ChannelInboundHandlerAdapter() {
                            @Override
                            public void channelRead(ChannelHandlerContext context, Object message) {
                                heardAt = System.nanoTime();
                                context.fireChannelRead(message);
                            }
                        });
                    }
                })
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
        return fields(keys, field, timeout);
    }

    /** @param atMost no longer than this, for somebody who has waited elsewhere already */
    public List<String> fields(List<String> keys, String field, Duration atMost) {
        return ask(redis -> keys.stream().map(key -> redis.hget(key, field)).toList(), atMost.compareTo(timeout) < 0 ? atMost : timeout);
    }

    public <T> T ask(Function<RedisAsyncCommands<String, String>, RedisFuture<T>> question) {
        return ask(redis -> List.of(question.apply(redis)), timeout).getFirst();
    }

    private <T> List<T> ask(Function<RedisAsyncCommands<String, String>, List<RedisFuture<T>>> questions, Duration atMost) {
        var connection = current.get();
        if (connection == null) {
            throw new Away("not connected");
        }
        long askedAt = System.nanoTime();
        try {
            return answers(questions.apply(connection.async()), askedAt + atMost.toNanos());
        } catch (TimeoutException e) {
            if (atMost.equals(timeout) && heardAt - askedAt < 0) {
                lose(connection, new Away("not a word within " + timeout.toMillis() + " ms"));
            }
            throw new Away("no answer in time");
        } catch (RedisCommandExecutionException e) {                         // it answers, so there is no reason to stop asking
            refused(e);
            throw new Away("refused");
        } catch (RedisException | CancellationException e) {
            lose(connection, e);
            throw new Away(e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Away("interrupted");
        }
    }

    /** An answer that is there is taken, however late it is by now. */
    private static <T> List<T> answers(List<RedisFuture<T>> asked, long until) throws TimeoutException, InterruptedException {
        var answers = new ArrayList<T>();
        long wait = until - LAST_LOOK.toNanos();
        boolean lastLook = false;
        for (var answer : asked) {
            while (!answer.isDone() && !answer.await(Math.max(0, wait - System.nanoTime()), TimeUnit.NANOSECONDS)) {
                if (lastLook) {
                    throw new TimeoutException();
                }
                lastLook = true;
                wait = System.nanoTime() + LAST_LOOK.toNanos();
            }
            try {
                answers.add(answer.get());
            } catch (ExecutionException e) {
                throw e.getCause() instanceof RedisException known ? known : new RedisException(e.getCause());
            }
        }
        return answers;                                                      // may hold nulls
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
