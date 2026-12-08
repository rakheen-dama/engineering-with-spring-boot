package com.engineeringwithspringboot.redis.feed;

import io.lettuce.core.RedisClient;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

/**
 * ❌ {@code PUBLISH} hands the message to whoever is subscribed right now and keeps nothing: delivery is
 * at most once. PUBLISH returns how many subscribers got it; while the subscriber is away that is 0, and
 * there is nothing to resume from when it comes back.
 */
@Component("pubsub")
class PubSubFeed implements Feed {

    private final RedisClient client;
    private final RedisCommands<String, String> redis;

    PubSubFeed(RedisClient client, RedisCommands<String, String> redis) {
        this.client = client;
        this.redis = redis;
    }

    @Override
    public void publish(String channel, String text) {
        redis.publish(channel, text);
    }

    @Override
    public Listener listen(String channel, String lastSeen, Consumer<Message> onMessage) {
        var connection = client.connectPubSub(); // a subscribed connection can do nothing else
        connection.addListener(new RedisPubSubAdapter<>() {
            @Override
            public void message(String from, String text) {
                onMessage.accept(new Message(null, text));
            }
        });
        connection.sync().subscribe(channel);
        return new Listener() {
            @Override
            public String lastSeen() {
                return null;
            }

            @Override
            public void close() {
                connection.close();
            }
        };
    }
}
