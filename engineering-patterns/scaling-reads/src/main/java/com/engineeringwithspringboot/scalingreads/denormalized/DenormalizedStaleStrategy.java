package com.engineeringwithspringboot.scalingreads.denormalized;

import com.engineeringwithspringboot.scalingreads.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component("denormalized-stale")
public class DenormalizedStaleStrategy implements ProductReadStrategy {

    private final ProductSummaryRepository summaries;

    DenormalizedStaleStrategy(ProductSummaryRepository summaries) {
        this.summaries = summaries;
    }

    @Override
    @Transactional(readOnly = true)
    public ProductView getProduct(long productId) {
        var s = summaries.findById(productId)
                .orElseThrow(() -> new ProductNotFoundException(productId));
        return new ProductView(s.getProductId(), s.getName(), null,
                s.getPrice(), s.getCategoryName(), s.getAvgRating(), s.getReviewCount());
    }

    // onProductUpdated is intentionally NOT overridden: the summary table
    // is never refreshed, so reads serve stale data after a price change.
}
