package com.engineeringwithspringboot.showcase.contention.app.support;

/**
 * Something the backend did for this request, said on purpose for the UI's "Behind the scenes" panel. Never names
 * another buyer.
 */
public record Fact(String key, String text) {
}
