package com.engineeringwithspringboot.showcase.instagram.processing.support;

/**
 * Something the backend did, said on purpose for the UI's "Behind the scenes" panel (contracts/README.md, "Facts",
 * lists every key). Never a token, an address that is a permission, or another person's data.
 */
public record Fact(String key, String text) {
}
