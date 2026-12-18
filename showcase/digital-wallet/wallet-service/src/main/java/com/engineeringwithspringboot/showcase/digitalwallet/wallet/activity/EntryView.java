package com.engineeringwithspringboot.showcase.digitalwallet.wallet.activity;

/** What a movement took from (below zero) or gave to an account, by a name to show. Never what the account has. */
public record EntryView(String account, long amount) {
}
