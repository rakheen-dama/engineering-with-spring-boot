package com.engineeringwithspringboot.showcase.scalingreads.app.reviews;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.scalingreads.app.Instance;
import com.engineeringwithspringboot.showcase.scalingreads.app.Stores;
import com.engineeringwithspringboot.showcase.scalingreads.app.catalogue.Books;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Count, average and page are right after every review, however many arrive at once. */
class ReviewsTest {

    private static Instance app;
    private static Reviews reviews;
    private static Books books;
    private long product;

    @BeforeAll
    static void start() {
        app = Instance.start(Stores.shared(), "app-1");
        reviews = app.context.getBean(Reviews.class);
        books = app.context.getBean(Books.class);
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    @BeforeEach
    void aNewProduct() {
        product = app.shop().product("10.00");
    }

    @Test
    void aReviewCountsOnceHoweverOftenItIsSentAndIsThereForTheNextReader() {
        app.read(product);
        var first = reviews.write(product, "alice", 4, "good");
        assertThat(first.value().isNew()).isTrue();
        assertThat(app.read(product).page()).satisfies(page -> {
            assertThat(page.reviews()).isEqualTo(1);
            assertThat(page.rating()).isEqualByComparingTo("4");
            assertThat(page.newest()).extracting(Review::comment).containsExactly("good");
        });

        var again = reviews.write(product, "alice", 4, "good");
        assertThat(again.value().isNew()).isFalse();
        assertThat(again.value().reviews()).isEqualTo(1);

        var changed = reviews.write(product, "alice", 1, "it broke").value();
        assertThat(changed.reviews()).isEqualTo(1);
        assertThat(changed.rating()).isEqualByComparingTo("1");
        assertThat(app.read(product).page().newest()).extracting(Review::comment).containsExactly("it broke");
        assertThat(books.check(product).agrees()).isTrue();
    }

    /** The lesson's refresh counted first and locked afterwards, which loses reviews that arrive together. */
    @Test
    void thirtyReviewsAtOnceAreAllCounted() throws Exception {
        var start = new CountDownLatch(1);
        var all = new ArrayList<Future<Long>>();
        try (var shoppers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 30; i++) {
                int shopper = i;
                all.add(shoppers.submit(() -> {
                    start.await();
                    return reviews.write(product, "shopper-" + shopper, 1 + shopper % 5, "").version();
                }));
            }
            start.countDown();
            for (var one : all) {
                one.get(10, TimeUnit.SECONDS);
            }
        }
        var check = books.check(product);
        assertThat(check.differences()).isEmpty();
        assertThat(check.reviews()).isEqualTo(30).isEqualTo(check.reviewsCounted());
        assertThat(check.rating()).isEqualByComparingTo(new BigDecimal("3"));
        assertThat(check.version()).as("one version for each").isEqualTo(31);
        assertThat(check.pendingRefresh()).isNull();
        assertThat(app.read(product).page().reviews()).isEqualTo(30);
    }

    @Test
    void theBooksNoticeACopyThatDiffersFromTheShop() {
        app.read(product);
        app.shop().jdbc.sql("UPDATE product_summaries SET price = 9.99 WHERE product_id = ?").param(product).update();
        assertThat(books.check(product)).satisfies(check -> {
            assertThat(check.agrees()).isFalse();
            assertThat(check.differences()).hasSize(9);      // the product's own price, and eight copies
        });
    }
}
