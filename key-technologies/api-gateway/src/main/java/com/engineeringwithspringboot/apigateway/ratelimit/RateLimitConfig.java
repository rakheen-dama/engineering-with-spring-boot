package com.engineeringwithspringboot.apigateway.ratelimit;

import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.AsyncProxyManager;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.codec.RedisCodec;
import io.lettuce.core.codec.StringCodec;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Episode 5: where Spring Cloud Gateway's {@code rateLimit} filter keeps its token buckets. It looks up
 * the one {@link AsyncProxyManager} bean; this one keeps each bucket in Redis, under the key the
 * route's key resolver returns, and updates it with compare-and-swap so instances can share it.
 */
@Configuration(proxyBeanMethods = false)
class RateLimitConfig {

    @Bean(destroyMethod = "shutdown")
    RedisClient redisClient(RedisEndpoint redis) {
        return RedisClient.create(redis.uri());
    }

    @Bean(destroyMethod = "close")
    StatefulRedisConnection<String, byte[]> bucketConnection(RedisClient client) {
        return client.connect(RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE));
    }

    @Bean
    AsyncProxyManager<String> redisBuckets(StatefulRedisConnection<String, byte[]> connection, RateLimitProperties limit) {
        return Bucket4jLettuce.casBasedBuilder(connection)
                // Redis drops a bucket once it would be full again anyway: idle clients cost nothing.
                .expirationAfterWrite(ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(Duration.ofSeconds(10)))
                .build()
                .asAsync();
    }
}
