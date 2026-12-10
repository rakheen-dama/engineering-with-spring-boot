package com.engineeringwithspringboot.apigateway.sharedcache;

/** A cached response: only 200s with {@code Cache-Control: public} are kept, so status is implied. */
record Cached(String contentType, String body) {
}
