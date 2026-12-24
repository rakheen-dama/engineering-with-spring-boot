package com.engineeringwithspringboot.scalingreads;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

/**
 * After a write, the next reader sees it. Each test reads the product before it writes, so a strategy that keeps a copy
 * holds the old answer by then: with nothing to go stale, a strategy that never evicts would pass too. The read is in
 * the tests, not in a {@code @BeforeEach}: subclasses flush Redis in theirs, which runs after this class's.
 */
public abstract class FreshnessContractTest extends ProductReadContractTest {

    private void readBeforeTheWrite() {
        var view = strategy(strategy()).getProduct(productId);
        assertThat(view.price()).as("price before the write").isEqualByComparingTo("29.99");
        assertThat(view.reviewCount()).as("review count before the write").isEqualTo(3);
    }

    @Test
    void afterPriceUpdate_readerGetsNewPrice() {
        readBeforeTheWrite();
        var newPrice = new BigDecimal("49.99");
        jdbc.sql("UPDATE product SET price = :price, version = version + 1, updated_at = now() WHERE id = :id")
                .param("price", newPrice).param("id", productId).update();

        strategy(strategy()).onProductUpdated(productId);

        var view = strategy(strategy()).getProduct(productId);
        assertThat(view.price()).as("after price update, reader must see the new price")
                .isEqualByComparingTo(newPrice);
    }

    @Test
    void afterNewReview_ratingsReflectIt() {
        readBeforeTheWrite();
        jdbc.sql("INSERT INTO review (product_id, rating, comment) VALUES (:pid, 1, 'Terrible')")
                .param("pid", productId).update();

        strategy(strategy()).onProductUpdated(productId);

        var view = strategy(strategy()).getProduct(productId);
        assertThat(view.reviewCount()).as("review count must include the new review").isEqualTo(4);
        assertThat(view.avgRating()).as("average must shift down")
                .isCloseTo(3.25, org.assertj.core.data.Offset.offset(0.01));
    }
}
