package com.engineeringwithspringboot.showcase.digitalwallet.notification.support;

/**
 * Something the backend did, said on purpose for the UI's "Behind the scenes" panel (contracts/README.md, "Facts",
 * lists every key). Never a token, a card number or another
 * person's balance.
 */
public record Fact(String key, String text) {
}
