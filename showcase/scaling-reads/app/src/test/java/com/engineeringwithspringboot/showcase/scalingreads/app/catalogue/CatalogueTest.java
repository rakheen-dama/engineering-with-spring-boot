package com.engineeringwithspringboot.showcase.scalingreads.app.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.scalingreads.app.Instance;
import com.engineeringwithspringboot.showcase.scalingreads.app.Plans;
import com.engineeringwithspringboot.showcase.scalingreads.app.Stores;
import com.engineeringwithspringboot.showcase.scalingreads.app.catalogue.Catalogue.Order;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.Refused;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The lists over the demo shop: in order, complete, and read from the index without sorting. */
class CatalogueTest {

    private static Stores stores;
    private static Instance app;
    private static Catalogue catalogue;

    @BeforeAll
    static void start() {
        stores = Stores.own();
        app = Instance.start(stores, "app-1", Map.of("DEMO_DATA", true));
        catalogue = app.context.getBean(Catalogue.class);
    }

    @AfterAll
    static void stop() {
        app.close();
        stores.stop();
    }

    @Test
    void theDemoShopIsComplete() {
        var jdbc = app.shop().jdbc;
        assertThat(jdbc.sql("SELECT count(*) FROM product_summaries s JOIN products p ON p.id = s.product_id "
                + "WHERE p.sku <> 'SPADE-1'").query(Integer.class).single()).isEqualTo(2_000);
        assertThat(jdbc.sql("SELECT count(*) FROM reviews").query(Integer.class).single()).isEqualTo(60_000);
        assertThat(jdbc.sql("SELECT count(*) FROM product_summaries s WHERE review_count <> (SELECT count(*) FROM reviews r "
                + "WHERE r.product_id = s.product_id)").query(Integer.class).single()).isZero();
    }

    @ParameterizedTest
    @EnumSource(Order.class)
    void pagesFollowOneAnotherWithoutGapsOrRepeats(Order order) {
        var seen = new ArrayList<ListRow>();
        String next = null;
        do {
            var page = catalogue.list("hand-tools", order, next, 24);
            seen.addAll(page.products());
            next = page.next();
        } while (next != null);

        assertThat(seen).extracting(ListRow::id).doesNotHaveDuplicates().hasSize(app.shop().jdbc
                .sql("SELECT count(*) FROM products WHERE category_id = 1").query(Integer.class).single());
        assertThat(seen).isSortedAccordingTo(order == Order.PRICE
                ? Comparator.comparing(ListRow::price).thenComparing(ListRow::id)
                : Comparator.comparing(ListRow::rating).thenComparing(ListRow::id).reversed());
    }

    @ParameterizedTest
    @EnumSource(Order.class)
    void aPageReadsItsRowsAndNoOthers(Order order) {
        for (boolean continued : new boolean[] {false, true}) {
            var plan = Plans.of(app.shop().jdbc, Catalogue.sql(order, continued).replace(":category", "1").replace(":value", "4.00")
                    .replace(":id", "900").replace(":limit", "25"));
            assertThat(plan.rowsRead()).as(plan.text()).isEqualTo(25);
            assertThat(plan.text()).contains("summaries_by_" + order.name().toLowerCase()).doesNotContain("\"Sort\"");
        }
    }

    @Test
    void addingTheSameSkuTwiceAddsItOnce() {
        var added = catalogue.add("SPADE-1", "Spade", "Digs.", new BigDecimal("24.50"), "hand-tools");
        assertThat(added.reviews()).isZero();
        assertThatThrownBy(() -> catalogue.add("SPADE-1", "Spade", "Digs.", new BigDecimal("24.50"), "hand-tools"))
                .isInstanceOf(Refused.class);
        assertThat(app.read(added.id()).page().price()).isEqualTo("24.50");
    }
}
