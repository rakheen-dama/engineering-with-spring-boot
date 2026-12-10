package com.engineeringwithspringboot.apidesign.ratelimit;

/** Which bucket a request draws a token from, and how many requests per minute that bucket allows. */
public record Limit(String bucket, long perMinute) {
}
