package com.engineeringwithspringboot.paymentsystem.gateway;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * Nonces seen within the signature window, in Redis so that every gateway instance sees the same ones: a request
 * replayed to another instance is caught too. One command per request: {@code SET nonce:<pk>:<nonce> 1 NX PX ...}.
 */
@Component
class NonceStore implements DisposableBean {

    private final RedisClient client;
    private final String prefix;
    private StatefulRedisConnection<String, String> connection;   // connected on first use: api-key mode needs none

    NonceStore(GatewayProperties properties) {
        var uri = RedisURI.create(properties.redis().uri());
        uri.setTimeout(Duration.ofSeconds(1));
        this.client = RedisClient.create(uri);
        this.prefix = properties.redis().prefix();
    }

    /** True the first time a merchant uses {@code nonce} within {@code ttl}; false for a replay. */
    boolean firstUse(String publishableKey, String nonce, Duration ttl) {
        return "OK".equals(redis().set(prefix + "nonce:" + publishableKey + ":" + nonce, "1",
                SetArgs.Builder.nx().px(ttl.toMillis())));
    }

    private synchronized RedisCommands<String, String> redis() {
        if (connection == null) {
            connection = client.connect();
        }
        return connection.sync();
    }

    @Override
    public synchronized void destroy() {
        if (connection != null) {
            connection.close();
        }
        client.shutdown();
    }
}
