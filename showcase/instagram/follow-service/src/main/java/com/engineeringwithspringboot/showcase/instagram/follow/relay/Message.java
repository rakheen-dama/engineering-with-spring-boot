package com.engineeringwithspringboot.showcase.instagram.follow.relay;

/** What is sent about one change. {@code traceparent}: the trace it belongs to, or null. */
public record Message(String body, String traceparent) {
}
