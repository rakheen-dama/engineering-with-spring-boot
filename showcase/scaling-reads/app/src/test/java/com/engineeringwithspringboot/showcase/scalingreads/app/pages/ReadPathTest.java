package com.engineeringwithspringboot.showcase.scalingreads.app.pages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.scalingreads.app.Instance;
import com.engineeringwithspringboot.showcase.scalingreads.app.Stores;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Reading.From;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

/** The lesson's contracts that still apply, and what one copy does with what it is told. */
class ReadPathTest {

    private static Instance app;
    private static StringRedisTemplate redis;
    private long product;

    @BeforeAll
    static void start() {
        app = Instance.start(Stores.shared(), "app-1");
        redis = app.context.getBean(StringRedisTemplate.class);
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    @BeforeEach
    void aNewProduct() {
        product = app.shop().product("10.00");
    }

    /** Lesson episode 8, HotKeyContractTest. */
    @Test
    void readsOfOneProductAreSpreadOverAllItsCopies() {
        app.read(product);
        var asked = new HashMap<Integer, Integer>();
        for (int i = 0; i < 800; i++) {
            var reading = app.read(product);
            assertThat(reading.from()).isEqualTo(From.CACHE);
            asked.merge(reading.copy(), 1, Integer::sum);
        }
        assertThat(asked).hasSize(8).allSatisfy((copy, reads) -> assertThat(reads).isBetween(50, 150));
    }

    /** Lesson episode 7, CoalescedCacheStrategyTest: missed just before the page was stored, arrives after it was. */
    @Test
    void theLateReaderLooksAgainAndDoesntRebuild() throws Exception {
        long before = app.shop().queries();
        app.copies.holdOneMiss();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var late = threads.submit(() -> app.read(product));
            try {
                app.copies.awaitMiss();
                assertThat(app.read(product).from()).isEqualTo(From.REBUILT);
            } finally {
                app.copies.letMissGo();
            }
            assertThat(late.get(10, TimeUnit.SECONDS).from()).isEqualTo(From.WAITED);
        }
        assertThat(app.shop().queries() - before).isEqualTo(1);
        // It had taken the product's turn before it looked. Kept, it would make the next rebuild wait a second for nobody.
        assertThat(redis.hasKey(Copies.turnKey(product))).as("the turn is given back").isFalse();
    }

    @Test
    void aCopyNeverGoesBackAndAMarkNeverWipesItsOwnVersionsPage() {
        var version1 = app.read(product).page();
        app.shop().price(product, "12.00");
        var version2 = app.read(product).page();
        long losses = app.gate.losses();

        assertThat(app.copies.store(version1, app.copies.now(), losses)).as("the newer version is named").isEqualTo(2);
        app.copies.mark(product, 1);
        app.copies.mark(product, 2);
        assertThat(app.copies.all(product)).allSatisfy(copy -> assertThat(copy.page()).isEqualTo(version2));

        app.copies.mark(product, 3);
        assertThat(app.copies.store(version2, app.copies.now(), losses)).isEqualTo(3);
        assertThat(app.copies.all(product)).allSatisfy(copy -> {
            assertThat(copy.version()).isEqualTo(3);
            assertThat(copy.page()).isNull();
        });
    }

    /** Redis itself may have stood still between taking the page in and storing it: the time limit is judged there. */
    @Test
    void whatIsTooLateIsRefusedByRedisItself() {
        var page = app.read(product).page();
        app.copies.mark(product, 2);
        var longAgo = app.copies.now() - Copies.REBUILD.toMillis() - 1;
        assertThat(app.copies.store(page, longAgo, app.gate.losses())).isEqualTo(Copies.TOO_LATE);
        assertThat(app.copies.all(product)).allSatisfy(copy -> assertThat(copy.version()).isEqualTo(2));
    }

    /** Taken for this change's answer, another one's would promise "everybody sees it now". */
    @Test
    void anAnswerAboutAnotherCopyIsNoAnswer() {
        assertThat(Copies.versionIn("product:42:5 8", "product:42:5")).isEqualTo(8);
        assertThatThrownBy(() -> Copies.versionIn("product:43:5 9", "product:42:5")).isInstanceOf(RedisGate.MixedUp.class)
                .hasMessage("wrote to product:42:5, got an answer about product:43:5 9");
    }

    @Test
    void everyCopyAndEveryMarkExpires() {
        app.read(product);
        assertThat(secondsLeft()).allSatisfy(left -> assertThat(left).isBetween(260L, 330L));
        app.shop().price(product, "12.00");
        assertThat(secondsLeft()).allSatisfy(left -> assertThat(left).isBetween(260L, 330L));
    }

    private HashSet<Long> secondsLeft() {
        return new HashSet<>(app.copies.all(product).stream().map(Copies.Held::secondsLeft).toList());
    }

    /** Problem 11: during a rolling update the other release keeps its pages in another field of the same keys. */
    @Test
    void twoReleasesWithDifferentPageFormatsShareTheMarks() {
        app.read(product);
        for (int copy = 1; copy <= Copies.COUNT; copy++) {
            redis.opsForHash().delete(Copies.key(product, copy), Copies.FIELD);
            redis.opsForHash().put(Copies.key(product, copy), "view2", "the other release's page");
        }

        assertThat(app.read(product).from()).as("its page is no page to us").isEqualTo(From.REBUILT);
        assertThat(redis.opsForHash().get(Copies.key(product, 3), "view2")).as("and ours doesn't take its away").isNotNull();

        app.shop().price(product, "12.00");
        assertThat(redis.opsForHash().multiGet(Copies.key(product, 3), List.of("v", Copies.FIELD, "view2")))
                .as("a change is the end of both").containsExactly("2", null, null);
    }

    @Test
    void aPageThatCantBeReadIsRebuilt() {
        app.read(product);
        for (int copy = 1; copy <= Copies.COUNT; copy++) {
            redis.opsForHash().put(Copies.key(product, copy), Copies.FIELD, "{not json");
        }
        assertThat(app.read(product).from()).isEqualTo(From.REBUILT);
        assertThat(app.read(product).from()).isEqualTo(From.CACHE);
    }
}
