package com.engineeringwithspringboot.elasticsearch.mapping;

import java.util.Map;

/** A marketplace listing. Sellers add free-form attributes ("signed": "yes", "edition": "first"). */
public record Listing(String id, String title, String author, Map<String, String> attributes) {
}
