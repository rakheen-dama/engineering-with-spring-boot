package com.engineeringwithspringboot.showcase.digitalwallet.wallet.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.ApiTest;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Postgres;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** Somebody's activity, and one movement: everything of theirs, and nothing of anybody else's. */
class MovementsTest extends ApiTest {

    @Test
    void somebodyElsesMovementDoesNotExist() {
        var ada = person("Ada", 5_000);
        var ben = person("Ben");
        var carol = person("Carol");
        var paid = pay(ada, ben, 1_000).get("/movement/id");
        var hold = step("cash_out_hold", ada, 500, reference("co_")).get("/movementId");

        for (var movement : List.of(paid, hold)) {
            var stranger = api.get("/api/movements/" + movement, carol.userId());
            var nobody = api.get("/api/movements/mv_0123456789abcdefABCDEFgh", carol.userId());
            assertRefused(stranger, 404, "not-found");
            assertThat(stranger.get("/detail")).as("nothing tells the two apart").isEqualTo(nobody.get("/detail"));
        }
        assertRefused(api.get("/api/movements/" + hold, ben.userId()), 404, "not-found");
        assertRefused(api.get("/api/movements/mv_1", ada.userId()), 404, "not-found");
        assertThat(ids(api.get("/api/movements", carol.userId()).json())).isEmpty();
    }

    @Test
    void bothSeeTheirSideOfAPaymentAndNeitherTheOthersBalance() {
        var ada = person("Ada", 8_765);
        var ben = person("Ben", 4_321);
        var paid = pay(ada, ben, 1_000).get("/movement/id");

        var hers = api.get("/api/movements/" + paid, ada.userId());
        var his = api.get("/api/movements/" + paid, ben.userId());

        assertThat(hers.number("/movement/effect")).isEqualTo(-1_000);
        assertThat(hers.get("/movement/other/name")).isEqualTo("Ben");
        assertThat(his.number("/movement/effect")).isEqualTo(1_000);
        assertThat(his.get("/movement/other/name")).isEqualTo("Ada");
        assertThat(his.json().get("entries")).isEqualTo(hers.json().get("entries"));
        assertThat(his.json().get("related")).isEmpty();
        assertThat(hers.text()).doesNotContain("4321", "5321", "7765", "usr_", "acc_");
        assertThat(his.text()).doesNotContain("8765", "7765", "5321", "usr_", "acc_");
    }

    @Test
    void aCashOutsMovementsTellItsWholeStory() {
        var ada = person("Ada", 5_000);
        var cashOut = reference("co_");
        var hold = step("cash_out_hold", ada, 2_000, cashOut).get("/movementId");
        var paid = step("cash_out_paid", ada, 2_000, cashOut).get("/movementId");
        var returned = step("cash_out_returned", ada, 2_000, cashOut).get("/movementId");

        var story = api.get("/api/movements/" + paid, ada.userId());

        assertThat(story.number("/movement/effect")).as("the money was on hold").isZero();
        assertThat(story.get("/movement/reference")).isEqualTo(cashOut);
        assertThat(story.json().get("movement").get("other").isNull()).isTrue();
        assertThat(story.json().get("entries").toString()).isEqualTo(
                "[{\"account\":\"On hold for cash-outs\",\"amount\":-2000},{\"account\":\"Paid out to banks\",\"amount\":2000}]");
        assertThat(story.json().get("related")).extracting(other -> other.at("/movement/id").asString())
                .containsExactly(hold, returned);
        assertThat(story.get("/related/0/entries/0/account")).isEqualTo("Ada");
        assertThat(ids(api.get("/api/movements", ada.userId()).json())).startsWith(returned, paid, hold);
    }

    /** What a shop spends comes from several parts of its balance: one line for it all the same. */
    @Test
    void theEntriesOfASplitAccountAreOneLine() {
        var shop = shop("Chloe's Café");
        for (int i = 0; i < 3; i++) {
            pay(person("Customer", 1_000), shop, 1_000);
        }
        var paid = pay(shop, person("Supplier"), 2_500).get("/movement/id");

        assertThat(api.get("/api/movements/" + paid, shop.userId()).json().get("entries").toString())
                .isEqualTo("[{\"account\":\"Chloe's Café\",\"amount\":-2500},{\"account\":\"Supplier\",\"amount\":2500}]");
    }

    @Test
    void pagesNeitherRepeatNorSkipWhileMoneyMoves() {
        var ada = person("Ada", 10_000);
        var ben = person("Ben", 10_000);
        var all = new ArrayList<>(ids(api.get("/api/movements", ada.userId()).json()));
        for (int i = 0; i < 7; i++) {
            all.add((i % 2 == 0 ? pay(ada, ben, 10) : pay(ben, ada, 10)).get("/movement/id"));
        }
        Postgres.admin("UPDATE movements SET created_at = (SELECT max(created_at) FROM movements WHERE from_account = '%1$s') WHERE '%1$s' IN (from_account, to_account)"
                .formatted(ada.account()));                    // all in the same microsecond: the id decides

        var seen = new ArrayList<String>();
        String cursor = null;
        do {
            var page = api.get("/api/movements?limit=3" + (cursor == null ? "" : "&cursor=" + cursor), ada.userId());
            assertThat(page.status()).isEqualTo(200);
            seen.addAll(ids(page.json()));
            cursor = page.json().get("nextCursor").isNull() ? null : page.get("/nextCursor");
            pay(ada, ben, 1);
        } while (cursor != null);

        assertThat(seen).hasSize(8).containsExactlyInAnyOrderElementsOf(all);
    }

    @ParameterizedTest
    @ValueSource(strings = {"limit=0", "limit=101", "limit=many", "limit=", "cursor=many", "cursor=", "cursor=%00",
            "cursor=MTIzLm12XzE", "cursor=OTk5OTk5OTk5OTk5OTk5OTk5OS5tdl8wMTIzNDU2Nzg5YWJjZGVmQUJDREVGZ2g"})
    void aPageNobodyGaveOutIsRefused(String query) {
        var refused = api.get("/api/movements?" + query, person("Ada").userId());

        if (query.equals("limit=")) {
            assertThat(refused.status()).as("as if it weren't there").isEqualTo(200);
            return;
        }
        assertRefused(refused, 400, "invalid-request");
        assertThat(refused.get("/errors/0/field")).isEqualTo(query.substring(0, query.indexOf('=')));
        assertThat(refused.text()).doesNotContain("many");
    }

    /** The test's tables are too small for Postgres to want an index, so it is only asked whether these would do. */
    @Test
    void whatThePagesAskHasAnIndex() throws Exception {
        assertThat(plan("SELECT * FROM movements WHERE reference = 'co_1'")).contains("movements_reference");
        assertThat(plan("SELECT sum(amount) FROM movements WHERE owner_account = 'a' "
                + "AND kind IN ('cash_out_hold', 'cash_out_paid', 'cash_out_given_back')")).contains("movements_on_hold");
    }

    private static String plan(String query) throws Exception {
        try (var admin = Postgres.admin(); var statement = admin.createStatement()) {
            statement.execute("SET enable_seqscan = off");
            var plan = new StringBuilder();
            try (var rows = statement.executeQuery("EXPLAIN " + query)) {
                while (rows.next()) {
                    plan.append(rows.getString(1)).append('\n');
                }
            }
            return plan.toString();
        }
    }

    private static List<String> ids(JsonNode page) {
        return StreamSupport.stream(page.get("items").spliterator(), false).map(item -> item.get("id").asString()).toList();
    }
}
