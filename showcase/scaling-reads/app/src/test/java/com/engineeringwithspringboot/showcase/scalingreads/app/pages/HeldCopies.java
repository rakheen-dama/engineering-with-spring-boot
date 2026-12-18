package com.engineeringwithspringboot.showcase.scalingreads.app.pages;

import com.engineeringwithspringboot.showcase.scalingreads.app.ThistlewickProperties;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The app's own {@link Copies}, except that a test can stop a rebuild between its reading and its storing, or let the
 * app "die" before it marks a change.
 */
@Primary
@Component
public class HeldCopies extends Copies {

    private volatile CountDownLatch arrived = new CountDownLatch(0);
    private volatile CountDownLatch goOn = new CountDownLatch(0);
    private volatile CountDownLatch missed = new CountDownLatch(0);
    private volatile CountDownLatch goOnAfterMiss = new CountDownLatch(0);
    public volatile boolean diesBeforeMarking;

    public HeldCopies(StringRedisTemplate redis, RedisGate gate, JsonMapper json, ThistlewickProperties properties,
                      @Value("${spring.data.redis.timeout}") Duration timeout) {
        super(redis, gate, json, properties, timeout);
    }

    /** The next rebuild stops after it has read Postgres and before it stores. */
    public void hold() {
        goOn = new CountDownLatch(1);
        arrived = new CountDownLatch(1);
    }

    public void awaitHeld() throws InterruptedException {
        if (!arrived.await(10, TimeUnit.SECONDS)) {
            throw new AssertionError("no rebuild got as far as storing");
        }
    }

    /** The next reader that finds nothing stops before it does anything about it; others aren't held. */
    public void holdOneMiss() {
        goOnAfterMiss = new CountDownLatch(1);
        missed = new CountDownLatch(1);
    }

    public void awaitMiss() throws InterruptedException {
        if (!missed.await(10, TimeUnit.SECONDS)) {
            throw new AssertionError("nobody missed the cache");
        }
    }

    public void letMissGo() {
        goOnAfterMiss.countDown();
    }

    @Override
    Copy read(long product, int copy) {
        var found = super.read(product, copy);
        if (found == null && first(missed)) {
            try {
                goOnAfterMiss.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return found;
    }

    private static synchronized boolean first(CountDownLatch latch) {
        boolean first = latch.getCount() > 0;
        latch.countDown();
        return first;
    }

    public void letGo() {
        goOn.countDown();
    }

    @Override
    public long store(ProductPage page, long began, long losses) {
        arrived.countDown();
        try {
            goOn.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return super.store(page, began, losses);
    }

    @Override
    public void mark(long product, long version) {
        if (diesBeforeMarking) {
            throw new ThreadDeathLike();
        }
        super.mark(product, version);
    }

    /** What a killed process leaves: nothing after the commit happens. */
    public static final class ThreadDeathLike extends Error {
        ThreadDeathLike() {
            super("killed", null, false, false);
        }
    }
}
