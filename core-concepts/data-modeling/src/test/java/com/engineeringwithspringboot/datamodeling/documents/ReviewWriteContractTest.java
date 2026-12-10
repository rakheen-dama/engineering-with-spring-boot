package com.engineeringwithspringboot.datamodeling.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.datamodeling.DataModelingTest;
import com.engineeringwithspringboot.datamodeling.db.Cost;
import com.engineeringwithspringboot.datamodeling.documents.ListingReviews.Review;
import com.engineeringwithspringboot.datamodeling.web.NotFound;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 5: adding a review costs a small, fixed amount of write-ahead log, whatever the listing already has:
 * at most <b>2 kB</b> per review on a listing with 10 reviews and on one with 1,000. The WAL is what Postgres
 * writes to disk and ships to every replica for a change, so it is the honest size of a write.
 * <p>Each listing gets 20 new reviews, each in its own transaction (one request each), and the test reports the
 * average. Review bodies are random letters, so compression can't hide the size of the document.
 */
@DataModelingTest
public abstract class ReviewWriteContractTest {

    static final int ADDED = 20;
    static final long BOUND = 2_048;

    @Autowired Map<String, ListingReviews> options;
    @Autowired Cost cost;

    protected abstract String strategy();

    @Test
    void addingAReviewCostsTheSameWhateverTheListingHolds() {
        var random = new Random(7);
        long small = walPerReview(10, random);
        long large = walPerReview(1_000, random);

        assertThat(Map.of("10 reviews", small, "1,000 reviews", large))
                .as("WAL bytes per added review, by how many reviews the listing already had")
                .allSatisfy((listing, bytes) -> assertThat(bytes).isLessThanOrEqualTo(BOUND));
    }

    @Test
    void aReviewForAListingThatDoesNotExistIsRefused() {
        assertThatThrownBy(() -> options.get(strategy()).addReview(-1, new Review("bo", 5, "Lovely")))
                .isInstanceOf(NotFound.class);
    }

    private long walPerReview(int existing, Random random) {
        var option = options.get(strategy());
        long listing = option.createListing("Armchair");
        option.importReviews(listing, reviews(existing, random));

        long wal = 0;
        for (var review : reviews(ADDED, random)) {
            wal += cost.of(option.schema(), () -> option.addReview(listing, review)).walBytes();
        }

        assertThat(option.count(listing)).isEqualTo(existing + ADDED);
        assertThat(option.newest(listing, 1)).hasSize(1);
        return wal / ADDED;
    }

    static List<Review> reviews(int count, Random random) {
        return IntStream.range(0, count).mapToObj(n -> new Review("reviewer-" + random.nextInt(100_000),
                1 + random.nextInt(5), letters(random, 120))).toList();
    }

    private static String letters(Random random, int length) {
        var text = new StringBuilder(length);
        for (int i = 0; i < length; i++) text.append((char) ('a' + random.nextInt(26)));
        return text.toString();
    }
}
