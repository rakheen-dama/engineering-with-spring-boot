package com.engineeringwithspringboot.showcase.uber.city.concert;

import com.engineeringwithspringboot.showcase.uber.city.concert.Concert.End;
import com.engineeringwithspringboot.showcase.uber.city.kerbline.Kerbline;
import com.engineeringwithspringboot.showcase.uber.city.map.Place;
import com.engineeringwithspringboot.showcase.uber.city.support.Refused;
import com.engineeringwithspringboot.showcase.uber.city.support.Refused.Code;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The concert is over: so many riders ask for a price each, and when all have one, all request at the same moment. Whoever has a ride
 * from an earlier one stays away, and the next number comes instead.
 */
@Component
public class Concerts {

    private static final Logger log = LoggerFactory.getLogger(Concerts.class);
    private static final int ALL = 200;
    private static final int AT_ONCE = 30;                           // while they get their prices: Kerbline has others to serve
    private static final double NEAREST = 3_000;
    private static final double FURTHEST = 8_000;

    /**
     * @param requested those who have a ride
     * @param nobody    were told that nobody was found
     * @param failed    got no ride after every try
     * @param startedAt when all of them requested
     */
    public record Standing(int riders, int requested, int matched, int nobody, int failed, Instant startedAt, Instant settledAt) {
    }

    private final Kerbline kerbline;
    private final ExecutorService lives = Executors.newVirtualThreadPerTaskExecutor();
    private Concert last;

    Concerts(Kerbline kerbline) {
        this.kerbline = kerbline;
    }

    /** Null before the first. */
    public synchronized Standing last() {
        return last == null ? null : last.standing();
    }

    /** @throws Refused {@code concert-running} until the last one's riders are settled */
    public synchronized void isOver(int riders, Place at) {
        if (last != null && !last.over()) {
            throw new Refused(Code.CONCERT_RUNNING);
        }
        var concert = new Concert(riders);
        last = concert;
        var priced = new CountDownLatch(riders);
        var go = new CountDownLatch(1);
        var next = new AtomicInteger();
        var places = new Semaphore(AT_ONCE);
        for (int i = 0; i < riders; i++) {
            lives.submit(() -> come(concert, at, next, places, priced, go));
        }
        lives.submit(() -> {
            priced.await();
            concert.started();
            go.countDown();
            return null;
        });
    }

    private void come(Concert concert, Place at, AtomicInteger next, Semaphore places, CountDownLatch priced, CountDownLatch go) {
        var settled = new boolean[1];
        try {
            Fan fan = null;
            String fareId = null;
            places.acquire();
            try {
                fan = whoIsFree(next);
                if (fan != null) {
                    fareId = fan.price(at, at.somewhere(NEAREST, FURTHEST, ThreadLocalRandom.current()));
                }
            } finally {
                places.release();
                priced.countDown();
            }
            go.await();
            var rideId = fareId == null ? null : fan.request(fareId);
            if (rideId != null) {
                concert.requested();
                fan.follow(rideId, end -> {
                    settled[0] = true;
                    concert.settled(end);
                });
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();                      // the city stops
        } catch (RuntimeException e) {
            log.error("a fan has lost the phone", e);
        } finally {
            if (!settled[0]) {
                concert.settled(End.FAILED);
            }
        }
    }

    private Fan whoIsFree(AtomicInteger next) {
        for (int number = next.getAndIncrement(); number < ALL; number = next.getAndIncrement()) {
            var fan = new Fan(number, kerbline);
            if (fan.free()) {
                return fan;
            }
        }
        return null;
    }

    @PreDestroy
    void close() {
        lives.shutdownNow();
    }
}
