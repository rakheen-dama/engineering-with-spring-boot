package com.engineeringwithspringboot.datamodeling.indexes;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.datamodeling.DataModelingTest;
import com.engineeringwithspringboot.datamodeling.db.Explain;
import java.util.Comparator;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 3: the shop page (a seller's 20 newest listings, out of 2,000) reads at most <b>21 rows</b> and needs
 * no Sort, so it costs the same however many listings the seller has.
 */
@DataModelingTest
public abstract class ShopPageContractTest {

    static final long SELLER = 42;
    static final int PAGE = 20;

    @Autowired Map<String, ShopPage> options;
    @Autowired Explain explain;

    protected abstract String strategy();

    @Test
    void returnsTheSellersNewestListings() {
        var page = explain.statement(options.get(strategy()).newest(SELLER, PAGE)).query(ShopPage.Listing.class).list();

        assertThat(page).hasSize(PAGE).allMatch(l -> l.sellerId() == SELLER)
                .isSortedAccordingTo(Comparator.comparing(ShopPage.Listing::createdAt).reversed());
    }

    @Test
    void readsNoMoreRowsThanThePageShows() {
        var plan = explain.plan(options.get(strategy()).newest(SELLER, PAGE));

        assertThat(plan.rowsRead("listings")).as("rows read for a page of %d: %s", PAGE, plan)
                .isLessThanOrEqualTo(PAGE + 1);
        assertThat(plan.has("Sort")).as("needs a Sort: %s", plan).isFalse();
    }
}
