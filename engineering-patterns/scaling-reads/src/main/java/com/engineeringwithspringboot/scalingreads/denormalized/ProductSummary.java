package com.engineeringwithspringboot.scalingreads.denormalized;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "product_summary")
public class ProductSummary {

    @Id
    @Column(name = "product_id")
    private Long productId;

    private String name;
    private BigDecimal price;

    @Column(name = "category_name")
    private String categoryName;

    @Column(name = "avg_rating")
    private double avgRating;

    @Column(name = "review_count")
    private int reviewCount;

    protected ProductSummary() {}

    public Long getProductId() { return productId; }

    public String getName() { return name; }

    public BigDecimal getPrice() { return price; }

    public String getCategoryName() { return categoryName; }

    public double getAvgRating() { return avgRating; }

    public int getReviewCount() { return reviewCount; }
}
