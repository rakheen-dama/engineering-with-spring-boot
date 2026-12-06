package com.engineeringwithspringboot.scalingreads;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "review")
public class Review {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "product_id")
    private Long productId;

    private int rating;
    private String comment;

    @Column(name = "created_at")
    private Instant createdAt;

    protected Review() {}

    public Review(Long productId, int rating, String comment) {
        this.productId = productId;
        this.rating = rating;
        this.comment = comment;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }

    public Long getProductId() { return productId; }

    public int getRating() { return rating; }

    public String getComment() { return comment; }

    public Instant getCreatedAt() { return createdAt; }
}
