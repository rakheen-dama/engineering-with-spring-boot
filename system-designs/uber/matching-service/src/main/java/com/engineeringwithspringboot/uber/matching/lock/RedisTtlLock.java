package com.engineeringwithspringboot.uber.matching.lock;

import com.engineeringwithspringboot.uber.matching.MatchRedis;
import com.engineeringwithspringboot.uber.matching.step.RideClient.Hold;
import io.lettuce.core.ScriptOutputType;
import java.util.UUID;

/**
 * A key per driver that Redis deletes by itself when the window ends: shared by all instances, and nobody has to live to
 * release it. What it can't do is stop a late answer, or survive Redis losing it; that is what ride-service checks when
 * the driver says yes (episode 5b).
 */
public class RedisTtlLock implements OfferLock {

    private final MatchRedis redis;
    private final String lock = MatchRedis.script("lock");
    private final String extend = MatchRedis.script("extend");
    private final String unlock = MatchRedis.script("unlock");

    public RedisTtlLock(MatchRedis redis) {
        this.redis = redis;
    }

    @Override
    public boolean acquire(String driverId, UUID offerId, long windowMillis) {
        Long mine = redis.commands().eval(lock, ScriptOutputType.INTEGER, new String[] {key(driverId)},
                offerId.toString(), String.valueOf(windowMillis));
        return mine == 1;
    }

    @Override
    public Hold hold() {
        return Hold.NONE;
    }

    /** The window begins when the offer is written down, a call later than the lock: it must not end before the offer. */
    @Override
    public void offered(String driverId, UUID offerId, long windowMillis) {
        redis.commands().eval(extend, ScriptOutputType.STATUS, new String[] {key(driverId)}, offerId.toString(),
                String.valueOf(windowMillis));
    }

    @Override
    public void ended(String driverId, UUID offerId) {
        redis.commands().eval(unlock, ScriptOutputType.STATUS, new String[] {key(driverId)}, offerId.toString());
    }

    private String key(String driverId) {
        return redis.key("lock:" + driverId);
    }
}
