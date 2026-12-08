package com.engineeringwithspringboot.elasticsearch.basics;

import java.time.LocalDate;
import java.util.List;

/** A document: any JSON object. This one is a book in our bookstore. */
public record Book(String id, String title, String author, String description,
                   double price, LocalDate publishDate, List<String> categories) {
}
