package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.IntegrationTest;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class OperatorApiTest extends IntegrationTest {

    @ParameterizedTest
    @ValueSource(strings = {"/operator/inquiries?state=closed", "/operator/inquiries?limit=0", "/operator/inquiries?limit=101",
            "/operator/inquiries?cursor=abc", "/operator/discrepancies?state=x", "/operator/discrepancies?cursor=%C3%A9",
            "/operator/ledger/open-items?cursor=aW5xdWlyaWVzOjE", "/operator/ledger/journals?reference=%00",
            "/operator/ledger/journals?limit=many"})
    void aWrongParameterIsA400(String path) {
        var answer = asOperator(path);
        assertThat(answer.status()).as(answer.body().toString()).isEqualTo(400);
        assertThat(answer.code()).isEqualTo("invalid-request");
    }

    @Test
    void aParameterOfTheWrongTypeIsNamedAndItsValueNotRepeated() {
        var answer = asOperator("/operator/inquiries?limit=4242424242424242");

        assertThat(answer.status()).isEqualTo(400);
        assertThat(answer.body().at("/errors/0/field").asString()).isEqualTo("limit");
        assertThat(answer.body().toString()).doesNotContain("4242");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "/operator/settlement-runs | {\"date\":\"18-12-2026\"}", "/operator/settlement-runs | {\"day\":\"2026-12-18\"}",
            "/operator/settlement-runs | {\"date\":\"0001-01-01\"}", "/operator/discrepancies/1/review | {\"note\":\" \"}",
            "/operator/discrepancies/1/review | {}", "/operator/discrepancies/x/review | {\"note\":\"a\"}"})
    void aWrongBodyIsA400(String path, String body) {
        var answer = asOperator(path, body);
        assertThat(answer.status()).as(answer.body().toString()).isEqualTo(400);
        assertThat(answer.code()).isEqualTo("invalid-request");
    }

    @Test
    void aDayThatHasNotBegunHasNoFile() {
        var answer = asOperator("/operator/settlement-runs", "{\"date\":\"" + LocalDate.now(ZoneOffset.UTC).plusDays(1) + "\"}");
        assertThat(answer.status()).isEqualTo(400);
        assertThat(answer.body().path("errors").get(0).path("field").asString()).isEqualTo("date");
    }

    @Test
    void anUnknownDiscrepancyIs404() {
        var answer = asOperator("/operator/discrepancies/999999999/review", "{\"note\":\"a\"}");
        assertThat(answer.status()).isEqualTo(404);
        assertThat(answer.code()).isEqualTo("not-found");
    }

    @Test
    void aPaymentsIdIsCheckedAndTheMerchantIsRequired() {
        assertThat(asMerchant("m_demo", "/v1/payment-intents/pi_short/history").status()).isEqualTo(400);
        assertThat(asOperator("/v1/balance").status()).as("no X-Merchant-Id").isEqualTo(400);
        assertThat(asMerchant("m_nobody", "/dashboard/balance").body().toString())
                .isEqualTo("{\"object\":\"balance\",\"available\":[]}");
    }

    @Test
    void pagesShowEveryOpenItemOnceOldestFirst() {
        var merchant = id("m_");
        for (int i = 0; i < 7; i++) {
            var reference = id("tx_");
            jdbc.sql("""
                    WITH j AS (INSERT INTO journals (kind, reference, merchant_id, currency)
                               VALUES ('charge', :ref, :merchant, 'eur') RETURNING id)
                    INSERT INTO entries (journal_id, account, merchant_id, reference, currency, amount)
                    SELECT id, a, :merchant, :ref, 'eur', v FROM j,
                        (VALUES ('network_receivable', 10), ('merchant_payable', -10)) AS e(a, v)""")
                    .param("ref", reference).param("merchant", merchant).update();
        }
        var seen = new ArrayList<String>();
        var since = new ArrayList<String>();
        String cursor = null;
        do {
            var page = asOperator("/operator/ledger/open-items?limit=3" + (cursor == null ? "" : "&cursor=" + cursor));
            for (var item : items(page)) {
                seen.add(item.path("reference").asString() + item.path("currency").asString());
                since.add(java.time.Instant.parse(item.path("since").asString()).toEpochMilli() + "");
            }
            var next = page.body().path("nextCursor");
            cursor = next.isNull() ? null : next.asString();
        } while (cursor != null);
        assertThat(new HashSet<>(seen)).hasSameSizeAs(seen).hasSizeGreaterThanOrEqualTo(7);
        assertThat(since).isSorted();
        assertThat(items(asOperator("/operator/ledger/journals?limit=7")))
                .allSatisfy(j -> assertThat(j.path("entries").toString()).isEqualTo(
                        "[{\"account\":\"network_receivable\",\"amount\":10},{\"account\":\"merchant_payable\",\"amount\":-10}]"));
    }
}
