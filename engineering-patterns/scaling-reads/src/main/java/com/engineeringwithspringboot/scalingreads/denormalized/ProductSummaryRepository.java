package com.engineeringwithspringboot.scalingreads.denormalized;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductSummaryRepository extends JpaRepository<ProductSummary, Long> {
}
