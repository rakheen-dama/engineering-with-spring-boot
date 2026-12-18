package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support;

/**
 * Something the backend did, said on purpose for the UI's "Behind the scenes" panel (contracts/README.md, "Facts",
 * lists every key). Never a card number, a key, a token or another merchant's data.
 */
public record Fact(String key, String text) {
}
