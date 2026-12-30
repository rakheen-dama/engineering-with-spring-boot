package com.engineeringwithspringboot.uber.matching;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.core.io.ClassPathResource;

/** Redis as matching-service's own user (keys under {@code match:*} only): episode 5's lock, episode 7's delay queue. */
public class MatchRedis implements AutoCloseable {

    private final RedisClient client;
    private final StatefulRedisConnection<String, String> connection;
    private final String prefix;

    MatchRedis(MatchingProperties.Redis properties) {
        this.client = RedisClient.create(RedisURI.builder(RedisURI.create(properties.uri()))
                .withAuthentication(properties.username(), properties.password().toCharArray())
                .withTimeout(properties.timeout()).build());
        this.connection = client.connect();
        this.prefix = properties.prefix();
    }

    public RedisCommands<String, String> commands() {
        return connection.sync();
    }

    public String key(String name) {
        return prefix + name;
    }

    public static String script(String name) {
        try {
            return new ClassPathResource("matching-service/" + name + ".lua").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close() {
        connection.close();
        client.shutdown(Duration.ZERO, Duration.ofSeconds(2));
    }
}
