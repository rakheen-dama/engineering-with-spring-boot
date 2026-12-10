package com.engineeringwithspringboot.vectordatabases.catalog;

import java.util.List;

/**
 * One kind of product in the generated catalogue. {@code query} is how a shopper might ask for it without using any
 * of the catalogue's own words: the labelled query the episodes measure relevance with.
 */
public record Kind(String name, List<String> nouns, List<String> features, String query) {
}
