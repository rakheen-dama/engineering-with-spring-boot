package com.engineeringwithspringboot.scalingreads;

import java.math.BigDecimal;

public record ProductView(
        long id,
        String name,
        String description,
        BigDecimal price,
        String categoryName,
        double avgRating,
        int reviewCount
) {}
