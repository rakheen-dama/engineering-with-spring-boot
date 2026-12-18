package com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts;

import java.util.Locale;

/** Somebody as everyone else knows them: never with their user id, which opens their account, or what they have. */
public record Person(String handle, String name, String kind) {

    public static Person of(Account account) {
        return new Person(account.handle(), account.name(), account.kind().name().toLowerCase(Locale.ROOT));
    }
}
