package com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth;

import com.engineeringwithspringboot.showcase.paymentsystem.gateway.support.Refused;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Nonces used within the signature window, in Redis, so that every gateway sees the same ones. */
@Component
class Nonces {

    private static final Logger log = LoggerFactory.getLogger(Nonces.class);

    private final StringRedisTemplate redis;

    Nonces(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** True for one caller only, whichever gateway it asks. Redis down, slow or full is a refusal, never a yes. */
    boolean firstUse(String publishableKey, String nonce, Duration keep) {
        try {
            return Boolean.TRUE.equals(redis.opsForValue()
                    .setIfAbsent("copperbell:nonce:" + publishableKey + ":" + nonce, "1", keep));
        } catch (DataAccessException e) {
            log.warn("Redis can't say whether a nonce is new: {}", e.getMessage());
            throw new Refused(Refused.Code.AUTH_UNAVAILABLE, "can't check the nonce now; sign again and retry");
        }
    }
}
