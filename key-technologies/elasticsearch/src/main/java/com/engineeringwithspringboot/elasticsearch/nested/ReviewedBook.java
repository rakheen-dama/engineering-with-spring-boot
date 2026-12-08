package com.engineeringwithspringboot.elasticsearch.nested;

import java.util.List;

/** Reviews live inside the book: read together, rarely updated (denormalised on purpose). */
public record ReviewedBook(String id, String title, List<Review> reviews) {
}
