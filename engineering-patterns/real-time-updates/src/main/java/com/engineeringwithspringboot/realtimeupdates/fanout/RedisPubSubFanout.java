package com.engineeringwithspringboot.realtimeupdates.fanout;

import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.SubscriptionListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Episode 6. Every instance publishes committed messages to the Redis channel {@code rooms:<id>},
 * and subscribes to the channels of the rooms its own clients watch. Clients may connect to any
 * instance; the endpoint servers stay interchangeable, and a least-connections load balancer is
 * all they need.
 *
 * <p>Redis Pub/Sub is fire-and-forget: it delivers only to subscriptions that are live at that
 * moment, and keeps nothing. Two consequences here:
 * <ul>
 *   <li>a new subscription must be confirmed by Redis before we replay from Postgres, or a message
 *       published in between is lost (we wait for {@code onChannelSubscribed});</li>
 *   <li>a message lost in transit (an instance's Redis connection blips) is not redelivered. The
 *       seq makes that a gap the next message fills, and the client gets it on reconnect.</li>
 * </ul>
 */
class RedisPubSubFanout implements Fanout {

    private final LocalSubscribers local;
    private final StringRedisTemplate redis;
    private final RedisMessageListenerContainer container;
    private final JsonMapper json;
    private final Map<Long, RoomChannel> channels = new ConcurrentHashMap<>();

    RedisPubSubFanout(LocalSubscribers local, StringRedisTemplate redis, RedisMessageListenerContainer container, JsonMapper json) {
        this.local = local;
        this.redis = redis;
        this.container = container;
        this.json = json;
    }

    @Override
    public void publish(Message message) {
        redis.convertAndSend(channel(message.roomId()), json.writeValueAsString(message));
    }

    @Override
    public Subscription subscribe(long roomId, Listener listener) {
        RoomChannel channel;
        synchronized (this) {
            channel = channels.computeIfAbsent(roomId, _ -> {
                var created = new RoomChannel();
                container.addMessageListener(created, ChannelTopic.of(channel(roomId)));
                return created;
            });
            local.add(roomId, listener);
        }
        channel.awaitSubscribed();
        return () -> {
            synchronized (this) {
                local.remove(roomId, listener);
                // The last listener may already be gone (a failed send, an eviction): check the room, not the call.
                if (local.count(roomId) == 0) {
                    var unused = channels.remove(roomId);
                    if (unused != null) container.removeMessageListener(unused);
                }
            }
        };
    }

    private static String channel(long roomId) {
        return "rooms:" + roomId;
    }

    /** One Redis channel subscription per room this instance has clients for. */
    private final class RoomChannel implements MessageListener, SubscriptionListener {

        private final CompletableFuture<Void> subscribed = new CompletableFuture<>();

        @Override
        public void onMessage(org.springframework.data.redis.connection.Message message, byte[] pattern) {
            local.dispatch(json.readValue(new String(message.getBody(), StandardCharsets.UTF_8), Message.class));
        }

        @Override
        public void onChannelSubscribed(byte[] channel, long count) {
            subscribed.complete(null);
        }

        void awaitSubscribed() {
            try {
                subscribed.get(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException("Redis never confirmed the subscription", e);
            }
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "realtime.fanout", havingValue = "pubsub")
    static class Wiring {

        @Bean
        RedisMessageListenerContainer roomChannels(RedisConnectionFactory connections) {
            var container = new RedisMessageListenerContainer();
            container.setConnectionFactory(connections);
            return container;
        }

        @Bean
        Fanout fanout(LocalSubscribers local, StringRedisTemplate redis, RedisMessageListenerContainer roomChannels, JsonMapper json) {
            return new RedisPubSubFanout(local, redis, roomChannels, json);
        }
    }
}
