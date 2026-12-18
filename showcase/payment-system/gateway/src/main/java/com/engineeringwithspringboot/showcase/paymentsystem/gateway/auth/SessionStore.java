package com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.session.config.SessionRepositoryCustomizer;
import org.springframework.session.data.redis.RedisSessionMapper;
import org.springframework.session.data.redis.RedisSessionRepository;

/**
 * Every call of a session saves when it was last used. One that does so just after the sign-out deleted the session
 * leaves half of it in Redis: a time, and nobody's. Spring Session would fail on reading that, each time anew. Here it
 * is no session: the repository deletes it, and its cookie is worth nothing.
 */
@Configuration(proxyBeanMethods = false)
class SessionStore {

    @Bean
    SessionRepositoryCustomizer<RedisSessionRepository> halfASessionIsNone() {
        var whole = new RedisSessionMapper();
        return sessions -> sessions.setRedisSessionMapper((id, stored) -> {
            try {
                return whole.apply(id, stored);
            } catch (IllegalStateException e) {      // a part is missing
                return null;
            }
        });
    }
}
