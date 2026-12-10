package com.engineeringwithspringboot.datamodeling.copies;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.datamodeling.DataModelingTest;
import com.engineeringwithspringboot.datamodeling.db.Cost;
import com.engineeringwithspringboot.datamodeling.support.HeldGate;
import java.util.Map;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 4: a seller renames themselves.
 * <ul>
 *   <li>The rename writes <b>1 row</b>, though the seller has 500 listings.</li>
 *   <li>A listing created while the rename runs shows the new name too: <b>0</b> cards with the old name.</li>
 * </ul>
 */
@DataModelingTest
public abstract class SellerNameContractTest {

    @Autowired Map<String, SellerNames> options;
    @Autowired Cost cost;
    @Autowired HeldGate gate;

    protected abstract String strategy();

    SellerNames option() {
        return options.get(strategy());
    }

    @AfterEach
    void openTheGate() {
        gate.disarm();
    }

    @Test
    void aRenameWritesOneRow() {
        long seller = option().createSeller("Ada's Antiques");
        for (int i = 1; i <= 500; i++) option().createListing(seller, "Listing " + i);

        var rename = cost.of(option().schema(), () -> option().rename(seller, "Ada & Co"));

        assertThat(option().cards(seller)).hasSize(500).allMatch(c -> c.sellerName().equals("Ada & Co"));
        assertThat(rename.rowsWritten()).as("rows written to rename a seller with 500 listings (%d bytes of WAL)",
                rename.walBytes()).isLessThanOrEqualTo(1);
    }

    @Test
    void aListingWrittenDuringARenameShowsTheNewName() throws Exception {
        long seller = option().createSeller("Ada's Antiques");
        option().createListing(seller, "Clock");
        var hold = gate.hold("listing", 1);

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var listing = pool.submit(() -> option().createListing(seller, "Mirror"));
            hold.awaitArrivals();           // the new listing is about to be written
            option().rename(seller, "Ada & Co");
            hold.open();
            listing.get();
        }

        var stale = option().cards(seller).stream().filter(c -> !c.sellerName().equals("Ada & Co")).toList();
        assertThat(stale).as("cards that still show the old name after the rename").isEmpty();
    }
}
