package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.lettuce.core.resource.Delay;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.data.redis.autoconfigure.ClientResourcesBuilderCustomizer;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * With Redis gone, a command fails at once instead of waiting out its timeout in a queue, and the client looks for it
 * again at least every 2 s (by default the pauses grow to 30 s, which would keep everyone out that long after it is back).
 */
@Configuration(proxyBeanMethods = false)
class RedisClient {

    @Bean
    LettuceClientOptionsBuilderCustomizer failAtOnce() {
        return options -> options.disconnectedBehavior(DisconnectedBehavior.REJECT_COMMANDS);
    }

    @Bean
    ClientResourcesBuilderCustomizer reconnectSoon() {
        return resources -> resources.reconnectDelay(Delay.exponential(100, 2_000, TimeUnit.MILLISECONDS, 2));
    }
}
