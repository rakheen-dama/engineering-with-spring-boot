package com.engineeringwithspringboot.showcase.youtube.processing.support;

/**
 * Something the backend did, said on purpose for the UI's "Behind the scenes" panel (contracts/README.md, "Facts",
 * lists every key). Never a token, a signed address or another
 * person's position.
 */
public record Fact(String key, String text) {
}
