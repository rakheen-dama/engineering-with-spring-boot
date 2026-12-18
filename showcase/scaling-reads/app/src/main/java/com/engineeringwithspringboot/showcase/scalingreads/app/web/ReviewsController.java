package com.engineeringwithspringboot.showcase.scalingreads.app.web;

import com.engineeringwithspringboot.showcase.scalingreads.app.reviews.Review;
import com.engineeringwithspringboot.showcase.scalingreads.app.reviews.Reviews;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.Fact;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.Names;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.NotFound;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/products/{id}/reviews")
class ReviewsController {

    record NewReview(@NotNull @Min(1) @Max(5) Integer rating, @NotNull @Size(max = 1_000) String comment) {
    }

    /**
     * @param rating          the product's average with this review in it
     * @param showsEverywhere every read from now on shows it; false: that may take a few seconds
     */
    record ReviewSaved(Review review, BigDecimal rating, int reviews, long version, boolean showsEverywhere, List<Fact> facts) {
    }

    record Older(List<Review> reviews, boolean more) {
    }

    private final Reviews reviews;

    ReviewsController(Reviews reviews) {
        this.reviews = reviews;
    }

    @Operation(summary = "Leave or change this shopper's review; sending it again changes nothing")
    @PutMapping("/{shopper}")
    ResponseEntity<ReviewSaved> write(@PathVariable long id,
                                      @PathVariable @Pattern(regexp = Names.PATTERN, message = Names.MESSAGE) String shopper,
                                      @Valid @RequestBody NewReview body) {
        var saved = reviews.write(id, shopper, body.rating(), body.comment().strip());
        var written = saved.value();
        return ResponseEntity.status(written.isNew() ? HttpStatus.CREATED : HttpStatus.OK).body(new ReviewSaved(written.review(),
                written.rating(), written.reviews(), saved.version(), saved.marked(), Facts.of("Review", saved)));
    }

    @Operation(summary = "This shopper's review")
    @GetMapping("/{shopper}")
    Review mine(@PathVariable long id, @PathVariable @Pattern(regexp = Names.PATTERN, message = Names.MESSAGE) String shopper) {
        return reviews.of(id, shopper).orElseThrow(() -> new NotFound("no review of product " + id + " by " + shopper));
    }

    @Operation(summary = "The reviews written before one, newest first")
    @GetMapping
    Older older(@PathVariable long id, @RequestParam(defaultValue = "9223372036854775807") long before,
                @RequestParam(defaultValue = "10") @Min(1) @Max(100) int limit) {
        var found = reviews.older(id, before, limit + 1);
        return new Older(found.subList(0, Math.min(limit, found.size())), found.size() > limit);
    }
}
