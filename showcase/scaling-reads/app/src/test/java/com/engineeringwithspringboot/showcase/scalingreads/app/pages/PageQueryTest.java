package com.engineeringwithspringboot.showcase.scalingreads.app.pages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.scalingreads.app.Instance;
import com.engineeringwithspringboot.showcase.scalingreads.app.Plans;
import com.engineeringwithspringboot.showcase.scalingreads.app.Stores;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.NotFound;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

/** The page comes from one statement, which is counted reliably and reads a handful of rows out of 20,000. */
class PageQueryTest {

    private static final long TROWEL = 1;

    private static Stores stores;
    private static Instance app;

    @BeforeAll
    static void start() {
        stores = Stores.own();
        app = Instance.start(stores, "app-1", Map.of("DEMO_DATA", true));
    }

    @AfterAll
    static void stop() {
        app.close();
        stores.stop();
    }

    @Test
    void showsWhatIsTrue() {
        var page = app.read(TROWEL).page();

        var truth = app.shop().jdbc.sql("SELECT count(*) AS n, round(avg(rating), 2) AS average FROM reviews WHERE product_id = 1")
                .query((row, i) -> new Object[] {row.getInt("n"), row.getBigDecimal("average")}).single();
        assertThat(page.reviews()).isEqualTo(truth[0]).isEqualTo(20_000);
        assertThat(page.rating()).isEqualTo(truth[1]);
        assertThat(page.price()).isEqualTo(new BigDecimal("18.50"));
        assertThat(page.category()).isEqualTo("Hand tools");
        assertThat(page.newest()).hasSize(ProductPage.NEWEST).extracting(review -> review.shopper())
                .containsExactly("gardener-20000", "gardener-19999", "gardener-19998", "gardener-19997", "gardener-19996");
    }

    @Test
    void readsSevenRowsOfTwentyThousand() {
        var plan = Plans.of(app.shop().jdbc, PageQuery.SQL.replace(":id", "1"));

        assertThat(plan.rowsRead()).as(plan.text()).isLessThanOrEqualTo(7);
        assertThat(plan.text()).contains("reviews_newest").doesNotContain("Seq Scan");
    }

    /** Risk 5: QA counts rebuilds by this statement's calls. */
    @Test
    void everyCallIsCountedAndNothingElseIs() {
        long product = app.shop().product("1.00");
        long before = app.shop().queries();
        app.read(product);
        for (int i = 0; i < 20; i++) {
            app.read(product);
        }
        assertThat(app.shop().queries() - before).isEqualTo(1);
    }

    @Test
    void aProductThatDoesntExistIsRememberedNowhere() {
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> app.read(987_654)).isInstanceOf(NotFound.class);
        }
        assertThat(app.copies.all(987_654)).allSatisfy(copy -> assertThat(copy.version()).isZero());
        assertThat(app.context.getBean(StringRedisTemplate.class)
                .hasKey(Copies.turnKey(987_654))).isFalse();
    }
}
