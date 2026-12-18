package com.engineeringwithspringboot.showcase.scalingreads.app.pages;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.scalingreads.app.Instance;
import com.engineeringwithspringboot.showcase.scalingreads.app.Stores;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Reading.From;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Redis freezes, or dies, while 200 people a second are reading: nobody is refused and nobody waits long. */
class RedisOutageTest {

    private record Told(Duration took, From from, boolean gateOpenBefore) {
    }

    private static Stores stores;
    private static Instance app;
    private long product;

    @BeforeAll
    static void start() {
        stores = Stores.own();
        app = Instance.start(stores, "app-1");
    }

    @AfterAll
    static void stop() {
        app.close();
        stores.stop();
    }

    @BeforeEach
    void aCachedProduct() {
        app.awaitCache();
        product = app.shop().product("10.00");
        app.read(product);
    }

    @Test
    void frozenRedisCostsTheFirstReadersItsTimeoutAndNobodyElseAnything() throws Exception {
        List<Told> told;
        stores.pause(stores.redis);
        try {
            told = readFor(Duration.ofSeconds(3));
        } finally {
            stores.unpause(stores.redis);
        }

        assertThat(told).hasSize(600);
        var waitedForRedis = told.stream().filter(Told::gateOpenBefore).toList();
        var afterwards = told.stream().filter(t -> !t.gateOpenBefore()).toList();
        System.out.printf("redis frozen: %d readers before the gate closed (slowest %d ms), %d after (slowest %d ms)%n",
                waitedForRedis.size(), slowest(waitedForRedis), afterwards.size(), slowest(afterwards));
        assertThat(waitedForRedis).as("at 200 a second, 200 ms long").hasSizeBetween(1, 80);
        assertThat(told).extracting(Told::took).allSatisfy(took -> assertThat(took).isLessThan(Duration.ofSeconds(2)));
        assertThat(told).extracting(Told::from).doesNotContain(From.CACHE);
        backWithin(Duration.ofSeconds(3));
    }

    @Test
    void killedRedisIsFoundAgainSoonAfterItIsBack() throws Exception {
        stores.killRedis();
        var told = readFor(Duration.ofSeconds(8));      // long enough for pauses between attempts to have grown
        assertThat(told).hasSize(1_600).extracting(Told::took)
                .allSatisfy(took -> assertThat(took).isLessThan(Duration.ofSeconds(2)));
        assertThat(told).extracting(Told::from).contains(From.REBUILT);
        assertThat(app.gate.isOpen()).isFalse();

        stores.startRedis();
        backWithin(Duration.ofSeconds(4));
    }

    private void backWithin(Duration most) {
        long start = System.nanoTime();
        Awaitility.await().atMost(most).pollInterval(Duration.ofMillis(20)).until(() -> app.read(product).from() == From.CACHE);
        System.out.printf("from the cache again after %d ms%n", (System.nanoTime() - start) / 1_000_000);
    }

    /** 200 a second, each on time whether or not the others have been answered. A failure fails the test. */
    private List<Told> readFor(Duration time) throws Exception {
        var answers = new ArrayList<Future<Told>>();
        try (var readers = Executors.newVirtualThreadPerTaskExecutor()) {
            long start = System.nanoTime();
            for (int i = 0; i < time.toMillis() / 5; i++) {
                LockSupport.parkNanos(start + i * 5_000_000L - System.nanoTime());
                answers.add(readers.submit(() -> {
                    var open = app.gate.isOpen();
                    long asked = System.nanoTime();
                    var reading = app.read(product);
                    return new Told(Duration.ofNanos(System.nanoTime() - asked), reading.from(), open);
                }));
            }
        }
        var told = new ArrayList<Told>();
        for (var answer : answers) {
            told.add(answer.get(1, TimeUnit.SECONDS));
        }
        return told;
    }

    private static long slowest(List<Told> told) {
        return told.stream().mapToLong(t -> t.took().toMillis()).max().orElse(0);
    }
}
