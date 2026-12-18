package com.engineeringwithspringboot.showcase.scalingreads.app.pages;

import static com.engineeringwithspringboot.showcase.scalingreads.app.Instance.price;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.scalingreads.app.Instance;
import com.engineeringwithspringboot.showcase.scalingreads.app.Stores;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Reading.By;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Reading.From;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * The problems that appear only when the lesson's episodes are combined, by their number in PLAN.md section 2. Two
 * instances on one Postgres and one Redis; a rebuild is stopped between reading and storing by {@link HeldCopies}.
 */
class CombinedProblemsTest {

    private static Stores stores;
    private static Instance a;
    private static Instance b;

    private final ExecutorService readers = Executors.newVirtualThreadPerTaskExecutor();
    private long product;

    @BeforeAll
    static void start() {
        stores = Stores.own();          // the last four break Redis
        a = Instance.start(stores, "app-a");
        b = Instance.start(stores, "app-b");
    }

    @AfterAll
    static void stop() {
        a.close();
        b.close();
        stores.stop();
    }

    @BeforeEach
    void aNewProduct() {
        a.awaitCache();
        b.awaitCache();
        product = a.shop().product("10.00");
    }

    @AfterEach
    void letEverybodyGo() {
        a.copies.letGo();
        b.copies.letGo();
        readers.shutdownNow();
    }

    @Test
    void problem2_anExpiredHotPageCostsOneRebuildNotEight() throws Exception {
        long before = a.shop().queries();

        var readings = atOnce(200, () -> a.read(product));

        assertThat(readings).extracting(Reading::from).filteredOn(From.REBUILT::equals).hasSize(1);
        assertThat(a.shop().queries() - before).isEqualTo(1);
        assertThat(a.copies.all(product)).extracting(Copies.Held::version).containsOnly(1L);
        var secondsLeft = a.copies.all(product).stream().mapToLong(Copies.Held::secondsLeft).summaryStatistics();
        assertThat(secondsLeft.getMax() - secondsLeft.getMin()).as("they expire together").isLessThanOrEqualTo(1);
    }

    @Test
    void problem3_aRebuildThatReadTheOldPriceCantStoreItAfterTheChange() throws Exception {
        a.copies.hold();
        var slow = readers.submit(() -> a.read(product));
        a.copies.awaitHeld();

        var saved = b.shop().price(product, "12.00");
        a.copies.letGo();

        assertThat(slow.get(10, TimeUnit.SECONDS).stored()).isEqualTo(Reading.Stored.NEWER_VERSION_EXISTS);
        for (int i = 0; i < 40; i++) {
            assertThat(b.read(product).page().price()).isEqualTo(price("12.00"));
        }
        assertThat(a.copies.all(product)).extracting(Copies.Held::version).containsOnly(saved.version());
    }

    @Test
    void problem4_whoComesAfterAChangeIsntGivenThePageOfARebuildFromBeforeIt() throws Exception {
        a.copies.hold();
        var early = readers.submit(() -> a.read(product));
        a.copies.awaitHeld();

        a.shop().price(product, "12.00");
        var late = new Waiting(() -> a.read(product));
        late.awaitParked();                     // in line behind the rebuild that has already read
        a.copies.letGo();

        assertThat(late.answer().page().price()).isEqualTo(price("12.00"));
        assertThat(early.get(10, TimeUnit.SECONDS).page().price()).as("asked before the change").isEqualTo(price("10.00"));
    }

    @Test
    void problem5_aChangeIsAnsweredOnlyWhenEveryCopyIsMarked() {
        a.read(product);
        assertThat(a.copies.all(product)).extracting(Copies.Held::version).containsOnly(1L);

        var saved = a.shop().price(product, "12.00");

        assertThat(saved.marked()).isTrue();
        assertThat(a.copies.all(product)).allSatisfy(copy -> {
            assertThat(copy.version()).isEqualTo(saved.version());
            assertThat(copy.page()).as("a mark, no page").isNull();
        });
        for (int i = 0; i < 40; i++) {
            assertThat(b.read(product).page().price()).isEqualTo(price("12.00"));
        }
        assertThat(a.shop().notes()).isZero();
    }

    @Test
    void problem6_twoInstancesRebuildAPageOnceBetweenThem() throws Exception {
        long before = a.shop().queries();
        a.copies.hold();
        var first = readers.submit(() -> a.read(product));
        a.copies.awaitHeld();

        var other = new Waiting(() -> b.read(product));
        other.awaitParked();
        a.copies.letGo();

        assertThat(first.get(10, TimeUnit.SECONDS).from()).isEqualTo(From.REBUILT);
        assertThat(other.answer()).satisfies(reading -> {
            assertThat(reading.from()).isEqualTo(From.WAITED);
            assertThat(reading.by()).isEqualTo(By.ANOTHER_INSTANCE);
        });
        assertThat(a.shop().queries() - before).isEqualTo(1);
    }

    @Test
    void problem6_aTurnWhoseHolderDiedCostsASecondAndNothingElse() {
        b.context.getBean(StringRedisTemplate.class).opsForValue()
                .set(Copies.turnKey(product), "somebody who was killed", Copies.REBUILD);
        long start = System.nanoTime();

        var reading = b.read(product);

        assertThat(reading.from()).isEqualTo(From.REBUILT);
        assertThat(reading.stored()).isEqualTo(Reading.Stored.IN_EVERY_COPY);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofMillis(900), Duration.ofSeconds(3));
    }

    @Test
    void problem7_aChangeWhoseWriterDiedBeforeMarkingShowsWithinSeconds() {
        a.read(product);
        a.copies.diesBeforeMarking = true;
        try {
            assertThatThrownBy(() -> a.shop().price(product, "12.00")).isInstanceOf(HeldCopies.ThreadDeathLike.class);
            assertThat(a.shop().jdbc.sql("SELECT price FROM product_summaries WHERE product_id = ?").param(product)
                    .query(BigDecimal.class).single()).as("it is saved").isEqualTo(price("12.00"));

            await().atMost(Duration.ofSeconds(4)).untilAsserted(() ->
                    assertThat(a.copies.all(product)).allSatisfy(copy -> assertThat(copy.version()).isEqualTo(2)));
            assertThat(b.read(product).page().price()).isEqualTo(price("12.00"));
            await().atMost(Duration.ofSeconds(2)).until(() -> a.shop().notes() == 0);
        } finally {
            a.copies.diesBeforeMarking = false;
        }
    }

    @Test
    void problem8_aRedisThatComesBackIsntBelievedUntilTheOpenNotesAreApplied() throws Exception {
        a.read(product);
        stores.pause(stores.redis);
        var older = new ArrayList<Reading>();
        try {
            assertThat(b.read(product).page().version()).as("b notices that Redis is away").isEqualTo(1);
            assertThat(b.gate.isOpen()).isFalse();
            a.copies.diesBeforeMarking = true;              // nothing about version 2 is on its way to Redis
            assertThatThrownBy(() -> a.shop().price(product, "12.00")).isInstanceOf(HeldCopies.ThreadDeathLike.class);
            assertThat(b.read(product).page().version()).as("straight from Postgres").isEqualTo(2);
        } finally {
            stores.unpause(stores.redis);                   // the page from before is still in it
        }
        var until = System.nanoTime() + Duration.ofSeconds(4).toNanos();
        while (System.nanoTime() < until) {
            var reading = b.read(product);
            if (reading.page().version() < 2) {
                older.add(reading);
            }
        }
        a.copies.diesBeforeMarking = false;
        assertThat(older.size()).as("old pages that b served after Redis came back").isZero();
        assertThat(b.read(product).from()).isEqualTo(From.CACHE);
        assertThat(a.shop().notes()).isZero();
    }

    @Test
    void problem8_aChangeWhileRedisIsFrozenIsSavedAndShowsEverywhereWithinSeconds() throws Exception {
        a.read(product);
        stores.pause(stores.redis);
        try {
            var saved = a.shop().price(product, "12.00");
            assertThat(saved.marked()).as("the answer says that it may take a few seconds").isFalse();
            assertThat(a.shop().notes()).isEqualTo(1);
            assertThat(a.read(product).page().price()).as("at this instance at once").isEqualTo(price("12.00"));
        } finally {
            stores.unpause(stores.redis);
        }
        await().atMost(Duration.ofSeconds(3)).until(() -> b.read(product).page().version() == 2);
        await().atMost(Duration.ofSeconds(3)).until(() -> a.shop().notes() == 0);
    }

    @Test
    void problem9_aRebuildIsntStoredInARedisThatRestartedInTheMeantime() throws Exception {
        a.copies.hold();
        var slow = readers.submit(() -> a.read(product));
        a.copies.awaitHeld();
        assertThat(b.shop().price(product, "12.00").marked()).isTrue();
        long losses = a.gate.losses();

        stores.restartRedis();                  // and the mark for version 2 is gone with it
        await().atMost(Duration.ofSeconds(10)).until(() -> a.gate.losses() > losses && a.gate.isOpen());
        a.copies.letGo();

        assertThat(slow.get(10, TimeUnit.SECONDS).stored()).isEqualTo(Reading.Stored.REDIS_AWAY);
        assertThat(a.read(product).page().price()).isEqualTo(price("12.00"));
        assertThat(a.read(product).from()).isEqualTo(From.CACHE);
    }

    @Test
    void problem9_aPageOnItsWayToARedisThatDiesIsntSentAgainToItsSuccessor() throws Exception {
        a.copies.hold();
        var slow = readers.submit(() -> a.read(product));
        a.copies.awaitHeld();
        assertThat(b.shop().price(product, "12.00").marked()).isTrue();

        stores.pause(stores.redis);
        a.copies.letGo();                       // sent, and never answered
        assertThat(slow.get(10, TimeUnit.SECONDS).stored()).isEqualTo(Reading.Stored.REDIS_AWAY);
        stores.killRedis();       // before it could run what is in its socket
        stores.startRedis();

        a.awaitCache();
        b.awaitCache();
        for (int i = 0; i < 40; i++) {
            assertThat(a.read(product).page().price()).isEqualTo(price("12.00"));
        }
        assertThat(a.copies.all(product)).extracting(Copies.Held::version).containsOnly(2L);
    }

    private List<Reading> atOnce(int n, Callable<Reading> read) throws Exception {
        var start = new CountDownLatch(1);
        var all = IntStream.range(0, n).mapToObj(i -> readers.submit(() -> {
            start.await();
            return read.call();
        })).toList();
        start.countDown();
        var readings = new ArrayList<Reading>();
        for (Future<Reading> one : all) {
            readings.add(one.get(10, TimeUnit.SECONDS));
        }
        return readings;
    }

    /** A reader on a thread of its own, so that the test can see when it has begun to wait for somebody. */
    private static final class Waiting {

        private final FutureTask<Reading> task;
        private final Thread thread;

        Waiting(Callable<Reading> read) {
            task = new FutureTask<>(read);
            thread = Thread.ofPlatform().daemon().start(task);
        }

        /** Waiting for a rebuild, here or in the other instance (its calls to Redis are far shorter). */
        void awaitParked() {
            await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(10)).until(() ->
                    task.isDone() || IntStream.range(0, 3).allMatch(i -> waitsForARebuild()));
        }

        private boolean waitsForARebuild() {
            for (var frame : thread.getStackTrace()) {
                if (frame.getClassName().equals(Rebuilds.class.getName()) && frame.getMethodName().startsWith("wait")
                        || frame.getClassName().equals(ProductPages.class.getName()) && frame.getMethodName().equals("pause")) {
                    return true;
                }
            }
            return false;
        }

        Reading answer() throws Exception {
            return task.get(10, TimeUnit.SECONDS);
        }
    }
}
