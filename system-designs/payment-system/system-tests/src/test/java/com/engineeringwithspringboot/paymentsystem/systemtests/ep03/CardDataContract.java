package com.engineeringwithspringboot.paymentsystem.systemtests.ep03;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.paymentsystem.systemtests.support.Cards;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Service;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemTest;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Topics;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.WireTap;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 3: who sees the card number. The customer pays through the shop's checkout; then every place the number
 * could have reached is searched for it: what the shop's server received, what passed through the gateway (where TLS
 * ends), every service's database outside the vault, and the change stream. {@code merchant.checkout}:
 * {@code merchant-server} ❌ | {@code hosted-fields} ❌ (passes the first test, not the second) |
 * {@code encrypted-fields}.
 */
abstract class CardDataContract extends SystemTest {

    private final WireTap gateway = new WireTap();

    protected abstract String checkout();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.MERCHANT, "merchant.checkout", checkout()).bean(Service.GATEWAY, gateway);
    }

    /** The customer pays with {@code card} through the shop's checkout page, as the page does it in this option. */
    private String pay(String card) {
        var session = shop.checkout();
        var intent = session.path("paymentIntent").asString();
        var response = switch (session.path("checkout").asString()) {
            case "merchant-server" -> shop.payWithCard(intent, card);
            case "hosted-fields" -> shop.payWithToken(intent,
                    browser.tokenize(session.path("publishableKey").asString(), card, false));
            case "encrypted-fields" -> shop.payWithToken(intent,
                    browser.tokenize(session.path("publishableKey").asString(), card, true));
            default -> throw new IllegalStateException(session.toString());
        };
        assertThat(response.ok().path("status").asString()).isEqualTo("succeeded");
        return intent;
    }

    @Test
    void theCustomerCanPay() {
        var intent = pay(Cards.unique());
        assertThat(api.status(intent)).isEqualTo("succeeded");
        assertThat(network.charged(intent)).isEqualTo(1);
    }

    @Test
    void theShopNeverReceivesTheCardNumber() {
        var card = Cards.unique();
        pay(card);

        assertThat(shop.received()).as("request bodies the shop's server received").noneMatch(b -> b.contains(card));
    }

    @Test
    void nothingBeforeTheVaultSeesTheCardNumber() throws SQLException {
        var card = Cards.unique();
        var intent = pay(card);
        awaitStatus(intent, "succeeded", java.time.Duration.ofSeconds(5));

        assertThat(gateway.seen()).as("request bodies through the gateway").noneMatch(b -> b.contains(card));
        for (var service : List.of(Service.PAYMENTS, Service.RECONCILIATION, Service.WEBHOOKS, Service.VAULT)) {
            assertThat(rows(service)).as("rows in %s's database", service).noneMatch(r -> r.contains(card));
        }
        for (var table : List.of("payment_intents", "transactions")) {
            assertThat(Topics.readAll(system.topic(table))).as("the change stream").noneMatch(r -> r.contains(card));
        }
    }

    /** Every row of every table in a service's database, as text (card-vault's numbers are ciphertext). */
    private List<String> rows(Service service) throws SQLException {
        var rows = new ArrayList<String>();
        try (var connection = system.connect(service); var statement = connection.createStatement()) {
            var tables = new ArrayList<String>();
            var rs = statement.executeQuery("SELECT tablename FROM pg_tables WHERE schemaname = 'public'");
            while (rs.next()) {
                tables.add(rs.getString(1));
            }
            for (var table : tables) {
                var all = statement.executeQuery("SELECT t::text FROM \"" + table + "\" t");
                while (all.next()) {
                    rows.add(all.getString(1));
                }
            }
        }
        return rows;
    }
}
