package com.engineeringwithspringboot.showcase.scalingreads.app.pages;

import static com.engineeringwithspringboot.showcase.scalingreads.app.Instance.price;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.scalingreads.app.Instance;
import com.engineeringwithspringboot.showcase.scalingreads.app.Stores;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Reading.From;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Reading.Stored;
import io.lettuce.core.cluster.api.async.RedisClusterAsyncCommands;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Found by QA and review: what a Redis that is frozen for long, or an instance that is, must not lead to. */
@ExtendWith(OutputCaptureExtension.class)
class RedisTroubleTest {

    private static Stores stores;
    private static Instance app;
    private static StringRedisTemplate redis;
    private final ExecutorService readers = Executors.newVirtualThreadPerTaskExecutor();
    private long product;

    @BeforeAll
    static void start() {
        stores = Stores.own();
        app = Instance.start(stores, "app-1");
        redis = app.context.getBean(StringRedisTemplate.class);
    }

    @AfterAll
    static void stop() {
        app.close();
        stores.stop();
    }

    @BeforeEach
    void aNewProduct() {
        app.awaitCache();
        product = app.shop().product("10.00");
    }

    @AfterEach
    void letEverybodyGo() {
        app.copies.letGo();
        readers.shutdownNow();
    }

    /** B1: thousands of marks piled up in the client until it had no memory left to read answers into. */
    @Test
    void nothingIsSentToARedisThatDoesntAnswer() {
        app.read(product);
        long before = scriptsRun();
        stores.pause(stores.redis);
        long began;
        try {
            app.read(product);                                          // waits 200 ms, and closes the gate
            assertThat(app.gate.isOpen()).isFalse();
            began = System.nanoTime();
            for (int i = 1; i <= 20; i++) {
                assertThat(app.shop().price(product, "11.%02d".formatted(i)).marked()).isFalse();
            }
            assertThat(Duration.ofNanos(System.nanoTime() - began)).as("nobody waits for it either").isLessThan(Duration.ofSeconds(2));
        } finally {
            stores.unpause(stores.redis);
        }
        app.awaitCache();
        assertThat(scriptsRun() - before).as("one open note is 8 marks, or 16 if two sweeps see it; not 20 times 8").isLessThanOrEqualTo(16);
        assertThat(app.read(product).page().price()).isEqualTo(price("11.20"));
    }

    private static long scriptsRun() {
        var eval = redis.execute((RedisCallback<String>) c -> c.serverCommands().info("commandstats").getProperty("cmdstat_eval"));
        return Long.parseLong(eval.replaceAll("calls=(\\d+),.*", "$1"));
    }

    /** B1: an answer that comes too late must not be taken for the answer to a later question. */
    @Test
    void aConnectionThatFailedOnceIsNeverUsedAgain() {
        long before = connection();
        stores.pause(stores.redis);
        try {
            app.read(product);
        } finally {
            stores.unpause(stores.redis);
        }
        app.awaitCache();
        assertThat(connection()).isNotEqualTo(before);
    }

    private static long connection() {
        return redis.execute((RedisCallback<Long>) c ->
                ((RedisClusterAsyncCommands<?, ?>) c.getNativeConnection()).clientId().toCompletableFuture().join());
    }

    /** B1: and if it happens all the same, nobody is shown a page they didn't ask for. */
    @Test
    void aPageOfAnotherProductIsNeverShown(CapturedOutput log) {
        long other = app.shop().product("99.00");
        app.read(product);
        app.read(other);
        for (int copy = 1; copy <= Copies.COUNT; copy++) {
            redis.opsForHash().put(Copies.key(product, copy), Copies.FIELD,
                    redis.opsForHash().get(Copies.key(other, copy), Copies.FIELD));
        }
        long losses = app.gate.losses();

        var reading = app.read(product);

        assertThat(reading.page().id()).isEqualTo(product);
        assertThat(reading.page().price()).isEqualTo(price("10.00"));
        assertThat(app.gate.losses()).as("and what else this connection says isn't believed").isGreaterThan(losses);
        assertThat(log).contains("ERROR").contains("asked for product " + product + ", got product " + other);
    }

    /**
     * B2: an instance stands still between reading and storing, for longer than the mark of a newer version lives. The
     * test doesn't wait for the marks to expire, it deletes them; the time a rebuild may take is the real one.
     */
    @Test
    void aRebuildThatTookTooLongStoresNothing() throws Exception {
        app.copies.hold();
        var asleep = readers.submit(() -> app.read(product));
        app.copies.awaitHeld();
        assertThat(app.shop().price(product, "12.00").marked()).isTrue();
        for (int copy = 1; copy <= Copies.COUNT; copy++) {
            redis.delete(Copies.key(product, copy));
        }
        Thread.sleep(6_200);                // what is tested is a time limit of 6 s, by Redis's clock
        app.copies.letGo();

        assertThat(asleep.get(10, TimeUnit.SECONDS).page().version()).isEqualTo(1);
        assertThat(app.copies.all(product)).as("the old page is in no copy").allSatisfy(copy -> assertThat(copy.version()).isZero());
        assertThat(app.read(product).page().price()).isEqualTo(price("12.00"));
    }

    /** R2: whoever waits for another instance waits for Redis, not for Postgres, and takes nobody's turn there. */
    @Test
    void waitingForAnotherInstanceTakesNoTurnAtTheDatabase() throws Exception {
        try (var one = Instance.start(stores, "app-2", Map.of("READ_TURNS", 1))) {
            redis.opsForValue().set(Copies.turnKey(product), "another instance", Copies.REBUILD);
            long other = app.shop().product("5.00");
            var waiting = readers.submit(() -> one.read(product));
            await().atMost(Duration.ofSeconds(2)).until(() -> one.rebuilding() == 1);

            long began = System.nanoTime();
            assertThat(one.read(other).from()).isEqualTo(From.REBUILT);
            assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofMillis(500));
            assertThat(waiting.get(10, TimeUnit.SECONDS).from()).isEqualTo(From.REBUILT);
        }
    }

    /**
     * R1: with 5 s to wait for an answer, so that the page is still on its way when Redis dies and is back. Its successor
     * is empty: it has no mark that would refuse the old page.
     */
    @Test
    void whatWasSentToARedisThatDiedIsntSentToItsSuccessor() throws Exception {
        try (var patient = Instance.start(stores, "app-3", Map.of("spring.data.redis.timeout", "5s"))) {
            patient.copies.hold();
            var slow = readers.submit(() -> patient.read(product));
            patient.copies.awaitHeld();
            assertThat(app.shop().price(product, "12.00").marked()).isTrue();
            stores.pause(stores.redis);
            patient.copies.letGo();
            Thread.sleep(300);                                          // it is in the dead server's socket now
            stores.killRedis();
            stores.startRedis();

            assertThat(slow.get(15, TimeUnit.SECONDS).stored()).isEqualTo(Stored.REDIS_AWAY);
            patient.awaitCache();
            app.awaitCache();
            assertThat(app.copies.all(product)).allSatisfy(copy -> assertThat(copy.version()).isNotEqualTo(1));
            assertThat(app.read(product).page().price()).isEqualTo(price("12.00"));
        }
    }
}
