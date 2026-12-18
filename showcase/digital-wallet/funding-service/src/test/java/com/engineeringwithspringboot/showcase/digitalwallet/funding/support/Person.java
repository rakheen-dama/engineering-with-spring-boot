package com.engineeringwithspringboot.showcase.digitalwallet.funding.support;

import org.springframework.jdbc.core.simple.JdbcClient;

/** Somebody with an account, a card and a bank; the network knows both by ids nobody else has, so a test can tell them apart. */
public record Person(String userId, String accountId, String card, String cardAtNetwork, String bank, String bankAtNetwork) {

    public static Person with(long balance, FakeWallet wallet, JdbcClient jdbc) {
        var user = Ids.next("usr_");
        var person = new Person(user, wallet.open(user, balance), Ids.next("pm_"), Ids.next("npm_").toLowerCase(),
                Ids.next("pm_"), Ids.next("npm_").toLowerCase());
        link(jdbc, person.card, user, person.cardAtNetwork, "card", "Visa", "4242");
        link(jdbc, person.bank, user, person.bankAtNetwork, "bank", "Test Bank", "6789");
        return person;
    }

    private static void link(JdbcClient jdbc, String id, String user, String networkId, String kind, String brand, String last4) {
        jdbc.sql("INSERT INTO payment_methods (id, user_id, network_id, kind, brand, last4) VALUES (?, ?, ?, ?, ?, ?)")
                .params(id, user, networkId, kind, brand, last4).update();
    }
}
