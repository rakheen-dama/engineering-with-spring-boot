package com.engineeringwithspringboot.showcase.uber.city.phone;

import com.engineeringwithspringboot.showcase.uber.city.kerbline.Kerbline;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** A driver's phone from going on duty to going off: one session (contracts/phone.md, "Pings" and "Going off duty"). */
final class Phone {

    private static final Logger log = LoggerFactory.getLogger(Phone.class);
    private static final int TRIES = 3;

    record Ping(UUID session, long seq, double lat, double lng) {
    }

    private final String driverId;
    private final Wheels wheels;
    private final Kerbline kerbline;
    private final Runnable sentHome;
    private final UUID session = UUID.randomUUID();
    private final Pings pings = new Pings();
    private final CountDownLatch heard = new CountDownLatch(1);
    private final CountDownLatch off = new CountDownLatch(1);
    private final CountDownLatch quiet = new CountDownLatch(1);
    private long seq;

    /** @param sentHome called if Kerbline says that this driver can't be on duty */
    Phone(String driverId, Wheels wheels, Kerbline kerbline, Runnable sentHome) {
        this.driverId = driverId;
        this.wheels = wheels;
        this.kerbline = kerbline;
        this.sentHome = sentHome;
    }

    /** Whether any ping of this session has been taken. */
    boolean heard() {
        return heard.getCount() == 0;
    }

    /** Pings, one at a time, until {@link #goOff}. */
    void run() {
        try {
            long began = System.nanoTime();
            long last = 0;
            for (long second = 0; !waitUntil(began, second); second = Math.max(second + 1, secondsSince(began))) {
                var before = wheels.here();
                var here = wheels.move(second - last);
                last = second;
                // By the look's own second, not by the clock: a millisecond too early would be a whole second too late.
                if (pings.due(second * 1_000, here, before.metresTo(here))) {
                    var answer = kerbline.ping(driverId, "/api/driver/position", new Ping(session, ++seq, here.lat(), here.lng()));
                    pings.sent(second * 1_000, here, answer.status() == 204);
                    if (answer.status() == 204) {
                        heard.countDown();
                    } else if (answer.refusedForGood()) {
                        log.warn("{} can't be on duty: {}", driverId, answer);
                        sentHome.run();
                        return;
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            quiet.countDown();
        }
    }

    /** No new ping, the one under way is waited for, and then no search finds this driver any more; at the latest after 30 s. */
    void goOff() throws InterruptedException {
        off.countDown();
        quiet.await(3, TimeUnit.SECONDS);
        for (int i = 0; i < TRIES; i++) {
            if (kerbline.ping(driverId, "/api/driver/off-duty", Map.of("session", session)).status() == 204) {
                return;
            }
            Thread.sleep(500);
        }
    }

    /** True once the phone is off. */
    private boolean waitUntil(long began, long second) throws InterruptedException {
        return off.await(began + Duration.ofSeconds(second).toNanos() - System.nanoTime(), TimeUnit.NANOSECONDS);
    }

    private static long secondsSince(long began) {
        return Duration.ofNanos(System.nanoTime() - began).toSeconds();
    }
}
