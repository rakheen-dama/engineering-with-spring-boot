package com.engineeringwithspringboot.elasticsearch.mapping;

public class RejectedListings extends RuntimeException {

    public RejectedListings(int rejected, String firstReason) {
        super(rejected + " listing(s) rejected by Elasticsearch, first reason: " + firstReason);
    }
}
