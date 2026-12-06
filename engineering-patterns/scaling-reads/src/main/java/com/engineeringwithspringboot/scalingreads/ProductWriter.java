package com.engineeringwithspringboot.scalingreads;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

@Service
public class ProductWriter {

    private final ProductRepository products;
    private final ReviewRepository reviews;

    ProductWriter(ProductRepository products, ReviewRepository reviews) {
        this.products = products;
        this.reviews = reviews;
    }

    @Transactional
    public void updatePrice(long productId, BigDecimal newPrice) {
        int updated = products.updatePrice(productId, newPrice);
        if (updated == 0) throw new ProductNotFoundException(productId);
    }

    @Transactional
    public Review addReview(long productId, int rating, String comment) {
        if (!products.existsById(productId)) throw new ProductNotFoundException(productId);
        return reviews.save(new Review(productId, rating, comment));
    }
}
