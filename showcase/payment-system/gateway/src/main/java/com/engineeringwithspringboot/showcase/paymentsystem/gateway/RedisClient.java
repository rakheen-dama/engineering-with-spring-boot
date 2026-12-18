package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.lettuce.core.resource.Delay;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.data.redis.autoconfigure.ClientResourcesBuilderCustomizer;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * One connection carries everyone's sessions, nonces and sign-in counts. One on which answers were lost is ended
 * ({@link LostAnswers}). With Redis standing still, only so many questions are kept: each holds on to its request until it
 * is answered, long after its caller has given up, and without a bound they fill the heap (a freeze of 45 s did).
 *
 * <p>With Redis gone, a command fails at once instead of waiting out its timeout in a queue, and the client looks for it
 * again at least every 2 s (by default the pauses grow to 30 s, which would keep everyone out that long after it is back).
 */
@Configuration(proxyBeanMethods = false)
class RedisClient {

    /** One for each of api.max-concurrent-requests, and some that nobody waits for any more. */
    private static final int MOST_ON_THEIR_WAY = 400;

    @Bean
    LettuceClientOptionsBuilderCustomizer failAtOnce() {
        return options -> options.disconnectedBehavior(DisconnectedBehavior.REJECT_COMMANDS)
                .requestQueueSize(MOST_ON_THEIR_WAY);
    }

    @Bean
    ClientResourcesBuilderCustomizer reconnectSoon() {
        return resources -> resources.nettyCustomizer(LostAnswers.endTheConnection())
                .reconnectDelay(Delay.exponential(100, 2_000, TimeUnit.MILLISECONDS, 2));
    }
}
