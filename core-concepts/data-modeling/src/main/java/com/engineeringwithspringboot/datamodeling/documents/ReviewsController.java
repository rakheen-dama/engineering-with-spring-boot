package com.engineeringwithspringboot.datamodeling.documents;

import com.engineeringwithspringboot.datamodeling.db.Cost;
import com.engineeringwithspringboot.datamodeling.web.Params;
import com.engineeringwithspringboot.datamodeling.web.Strategies;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Episode 5's endpoints, under {@code /documents}. Adding a review answers with the WAL it cost. */
@RestController
class ReviewsController {

    private final Map<String, ListingReviews> options;
    private final Cost cost;

    ReviewsController(Map<String, ListingReviews> options, Cost cost) {
        this.options = options;
        this.cost = cost;
    }

    /** A listing that already has {@code reviews} reviews. */
    @PostMapping("/documents/listings")
    Map<String, Long> listing(@RequestParam String strategy, @RequestParam String title,
                              @RequestParam(defaultValue = "1000") int reviews) {
        var option = Strategies.pick(options, strategy);
        int count = Params.seed("reviews", reviews);
        long id = option.createListing(title);
        option.importReviews(id, IntStream.rangeClosed(1, count)
                .mapToObj(n -> new ListingReviews.Review("reviewer-" + n, 1 + n % 5, "Imported review number " + n))
                .toList());
        return Map.of("id", id);
    }

    @PostMapping("/documents/listings/{id}/reviews")
    Map<String, Long> review(@RequestParam String strategy, @PathVariable long id,
                             @RequestBody ListingReviews.Review review) {
        var option = Strategies.pick(options, strategy);
        var added = cost.of(option.schema(), () -> option.addReview(id, review));
        return Map.of("walBytes", added.walBytes(), "reviews", (long) option.count(id));
    }

    @GetMapping("/documents/listings/{id}/reviews")
    List<ListingReviews.Review> newest(@RequestParam String strategy, @PathVariable long id,
                                       @RequestParam(defaultValue = "10") int limit) {
        return Strategies.pick(options, strategy).newest(id, Params.page(limit));
    }
}
