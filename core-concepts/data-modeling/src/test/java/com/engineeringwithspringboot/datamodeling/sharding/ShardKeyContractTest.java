package com.engineeringwithspringboot.datamodeling.sharding;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.datamodeling.DataModelingTest;
import com.engineeringwithspringboot.datamodeling.sharding.ShardedListings.Listing;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 6: a marketplace on four shards. 1,000 sellers have a year of history (12,000 listings since January),
 * then 2,000 listings arrive in the last hour.
 * <ul>
 *   <li>The last hour's writes spread out: the busiest shard takes at most <b>1.5×</b> the average.</li>
 *   <li>A seller's shop, the main query, asks <b>1 shard</b> and finds all their listings.</li>
 * </ul>
 */
@DataModelingTest
public abstract class ShardKeyContractTest {

    static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");
    static final Instant YEAR_START = Instant.parse("2026-01-01T00:00:00Z");
    static final Instant HOUR_AGO = NOW.minus(Duration.ofHours(1));
    static final int SELLERS = 1_000;
    static final int RECENT = 2_000;

    @Autowired Map<String, ShardKey> options;
    @Autowired ShardedListings listings;
    @Autowired Shards shards;

    List<Listing> written;

    protected abstract String strategy();

    @BeforeEach
    void aYearOfListingsThenABusyHour() {
        listings.clear();
        var random = new Random(11);
        written = new ArrayList<>();
        long span = Duration.between(YEAR_START, HOUR_AGO).toSeconds();
        for (long seller = 1; seller <= SELLERS; seller++) {
            for (int i = 0; i < 12; i++) {
                written.add(listing(seller, YEAR_START.plusSeconds((long) (random.nextDouble() * span))));
            }
        }
        for (int i = 0; i < RECENT; i++) {
            written.add(listing(1 + random.nextInt(SELLERS), HOUR_AGO.plusSeconds(random.nextInt(3_600))));
        }
        listings.add(options.get(strategy()), written);
    }

    @Test
    void theLastHoursWritesSpreadAcrossTheShards() {
        long[] perShard = listings.createdSince(HOUR_AGO);
        double average = (double) RECENT / perShard.length;
        double busiest = Arrays.stream(perShard).max().orElseThrow() / average;

        assertThat(Arrays.stream(perShard).sum()).isEqualTo(RECENT);
        assertThat(busiest).as("busiest shard's share of the last hour's %d writes, against the average (per shard: %s)",
                RECENT, Arrays.toString(perShard)).isLessThanOrEqualTo(1.5);
    }

    @Test
    void aSellersShopAsksOneShard() {
        long seller = 77;
        long expected = written.stream().filter(l -> l.sellerId() == seller).count();

        long[] before = shards.readsSoFar();
        var shop = listings.shop(options.get(strategy()), seller);

        assertThat(shop).as("seller %d's listings", seller).hasSize((int) expected);
        assertThat(shardsReadSince(before)).as("shards asked to show one seller's shop").isEqualTo(1);
    }

    /** How many shards were read from since {@code before}, as counted by {@link Shards#reader(int)}. */
    long shardsReadSince(long[] before) {
        long[] after = shards.readsSoFar();
        int asked = 0;
        for (int shard = 0; shard < after.length; shard++) if (after[shard] > before[shard]) asked++;
        return asked;
    }

    private Listing listing(long seller, Instant createdAt) {
        long id = written.size() + 1;
        return new Listing(id, seller, "Listing " + id, createdAt);
    }
}
