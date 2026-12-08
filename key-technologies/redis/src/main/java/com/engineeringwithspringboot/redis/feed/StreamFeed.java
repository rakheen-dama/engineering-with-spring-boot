package com.engineeringwithspringboot.redis.feed;

import io.lettuce.core.Limit;
import io.lettuce.core.Range;
import io.lettuce.core.RedisClient;
import io.lettuce.core.XReadArgs;
import io.lettuce.core.XReadArgs.StreamOffset;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

/**
 * ✅ {@code XADD feed:<channel>} keeps every message in a stream, each with an id. A listener reads with
 * {@code XREAD BLOCK ... STREAMS feed:<channel> <last id>}, so after a reconnect it resumes exactly after
 * the last message it saw. The cost is memory: cap the stream ({@code MAXLEN}) in a real system.
 */
@Component("stream")
class StreamFeed implements Feed {

    static final Duration BLOCK = Duration.ofMillis(200);

    private final RedisClient client;
    private final RedisCommands<String, String> redis;

    StreamFeed(RedisClient client, RedisCommands<String, String> redis) {
        this.client = client;
        this.redis = redis;
    }

    static String key(String channel) {
        return "feed:" + channel;
    }

    @Override
    public void publish(String channel, String text) {
        redis.xadd(key(channel), Map.of("text", text));
    }

    @Override
    public Listener listen(String channel, String lastSeen, Consumer<Message> onMessage) {
        var from = lastSeen != null ? lastSeen : newestId(channel); // before connecting: a failure here leaks nothing
        return new StreamListener(client.connect(), key(channel), from, onMessage);
    }

    /** "From now on": the id of the newest entry, or 0-0 for an empty stream. */
    private String newestId(String channel) {
        var newest = redis.xrevrange(key(channel), Range.create("-", "+"), Limit.from(1));
        return newest.isEmpty() ? "0-0" : newest.getFirst().getId();
    }

    /**
     * Reads on its own connection ({@code XREAD BLOCK} holds it while it waits) on a virtual thread. It records
     * each entry's id before handing the message on, so {@link #lastSeen()} never lags what was delivered, and
     * {@link #close()} waits for the reader to stop, so a closed listener delivers nothing more.
     */
    private static final class StreamListener implements Listener {

        private final StatefulRedisConnection<String, String> connection;
        private final String key;
        private final Consumer<Message> onMessage;
        private final Thread reader;
        private volatile String last;
        private volatile boolean open = true;

        StreamListener(StatefulRedisConnection<String, String> connection, String key, String from,
                       Consumer<Message> onMessage) {
            this.connection = connection;
            this.key = key;
            this.onMessage = onMessage;
            this.last = from;
            this.reader = Thread.ofVirtual().start(this::read);
        }

        @SuppressWarnings("unchecked") // XREAD takes StreamOffset varargs
        private void read() {
            try (connection) {
                while (open) {
                    for (var entry : connection.sync().xread(XReadArgs.Builder.block(BLOCK), StreamOffset.from(key, last))) {
                        if (!open) return; // fetched just as the listener closed: the next listener resumes from `last`
                        last = entry.getId();
                        onMessage.accept(new Message(entry.getId(), entry.getBody().get("text")));
                    }
                }
            }
        }

        @Override
        public String lastSeen() {
            return last;
        }

        /**
         * Stops reading; returns once the reader has finished its current XREAD (at most {@link #BLOCK}). Called
         * from {@code onMessage}, it returns at once: the reader stops when the callback returns.
         */
        @Override
        public void close() {
            open = false;
            if (Thread.currentThread() == reader) return;
            try {
                reader.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
