package com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.OutsideTest;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Postgres;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Together;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/** The crowd against a Pennywell that loses answers and goes away: what it was told is what moved. */
class CrowdTest extends OutsideTest {

    private static final String RUNS = "/api/demo/crowd/runs";

    @Autowired
    Crowd crowd;

    @BeforeEach
    void people() {
        PENNYWELL.open("cafe", "shop", 700);
        PENNYWELL.open("cafeteria", "person", 0);
        PENNYWELL.open("ada", "person", 5000);
        PENNYWELL.open("ben", "person", 5000);
    }

    @AfterEach
    void theRunIsOver() {
        PENNYWELL.away = false;
        await().atMost(Duration.ofSeconds(30)).until(() -> runs().path("items").valueStream().allMatch(r -> !r.path("endedAt").isNull()));
    }

    @Test
    void theLunchRushTellsWhatTheLedgerSays() {
        var begun = start(rush("cafe"));
        assertThat(begun.path("id").asString()).matches("run_[0-9A-Za-z]{24}");
        assertThat(begun.path("state").asString()).isEqualTo("preparing");
        assertThat(begun.path("ledger").isNull()).isTrue();
        assertThat(begun.path("people").isArray()).isTrue();

        var run = ended(begun);
        assertAddsUp(run, "done");
        int paid = run.at("/told/paid").asInt();
        assertThat(paid).isEqualTo(run.at("/told/payments").asInt()).isGreaterThan(50);
        assertThat(PENNYWELL.balance("cafe")).isEqualTo(700 + paid);
        assertThat(run.at("/ledger/received").asLong()).isEqualTo(paid);
        assertThat(PENNYWELL.handles()).contains("crowd-01", "crowd-06").doesNotContain("crowd-07");
        assertThat(PENNYWELL.topUps()).isEqualTo(6);

        // The shop spends what it got; the run says what it moved all the same.
        PENNYWELL.give("cafe", -paid);
        assertThat(get(run)).isEqualTo(run);

        ended(start(rush("cafe")));                                     // at once: it said it was done, so the next can begin
        assertThat(PENNYWELL.topUps()).as("the customers still have enough").isEqualTo(6);
    }

    @Test
    void aPaymentWhoseAnswerIsLostIsSentAgainAndCountedOnce() {
        PENNYWELL.loseEvery = 7;                                       // done, and the connection breaks before the answer

        var run = ended(start(backAndForth()));

        assertAddsUp(run, "done");
        assertThat(run.at("/told/payments").asInt()).isEqualTo(100);
        assertThat(run.at("/told/paid").asInt()).isEqualTo(100);
        assertThat(run.at("/told/repeated").asInt()).as("heard on the second try that it had been paid").isGreaterThan(5);
        assertThat(run.at("/told/retries").asInt()).isGreaterThanOrEqualTo(run.at("/told/repeated").asInt());
        assertThat(PENNYWELL.movements()).as("one movement each").isEqualTo(100);
        assertThat(PENNYWELL.balance("ada")).isEqualTo(5000);
        assertThat(run.at("/ledger/received").asLong()).isZero();
        assertThat(PENNYWELL.mostTransfersAtOnce()).isBetween(2, 8);
    }

    @Test
    void aRushWaitsForAWalletThatIsAwayAndThenFinishes() throws Exception {
        PENNYWELL.loseEvery = 50;
        var begun = start(rush("cafe"));
        await().atMost(Duration.ofSeconds(10)).until(() -> get(begun).at("/told/paid").asInt() > 20);
        PENNYWELL.away = true;

        await().atMost(Duration.ofSeconds(5)).until(() -> get(begun).at("/told/waiting").asInt() == 6);
        var meanwhile = get(begun);
        assertThat(meanwhile.path("ledger").isNull()).as("the last it heard").isFalse();
        await().atMost(Duration.ofSeconds(5)).until(() -> get(begun).path("state").asString().equals("finishing"));
        assertThat(get(begun).at("/told/waiting").asInt()).as("nobody gives up").isEqualTo(6);
        PENNYWELL.away = false;

        var run = ended(begun);
        assertAddsUp(run, "done");
        assertThat(run.at("/told/givenUp").asInt()).isZero();
        assertThat(run.at("/told/failed").asInt()).isZero();
        assertThat(run.at("/told/paid").asInt()).isEqualTo(PENNYWELL.movements());
        assertThat(PENNYWELL.balance("cafe")).isEqualTo(700 + run.at("/told/paid").asInt());
    }

    /** The tally is kept in memory while it can't be saved, and the run isn't over for anybody before it is. */
    @Test
    void aRunGoesOnWhileItsOwnDatabaseIsAway() throws Exception {
        var begun = start(rush("cafe"));
        await().atMost(Duration.ofSeconds(10)).until(() -> get(begun).at("/told/paid").asInt() > 20);
        try (var _ = Postgres.away("outside")) {
            await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(6)).until(() -> get(begun).at("/told/paid").asInt() > 20);
            assertThat(demo(HttpMethod.GET, RUNS, null).getStatusCode().value()).as("the list needs it").isEqualTo(503);
            assertThat(charge("tu_x", 100).getStatusCode().value()).as("and so does the network").isEqualTo(503);
        }
        var run = ended(begun);
        assertAddsUp(run, "done");
        assertThat(run.at("/told/paid").asInt()).isEqualTo(PENNYWELL.movements());
        assertThat(runs().path("items").get(0)).isEqualTo(run);
    }

    @Test
    void whoeverGetsNoAnswerForTooLongGivesUp() {
        var begun = start(rush("cafe"));
        await().atMost(Duration.ofSeconds(10)).until(() -> get(begun).at("/told/paid").asInt() > 20);
        PENNYWELL.away = true;
        var run = ended(begun);
        assertThat(run.at("/told/payments").asInt()).isEqualTo(run.at("/told/paid").asInt() + run.at("/told/givenUp").asInt());
        assertThat(run.at("/told/waiting").asInt()).isZero();
        assertThat(run.at("/told/givenUp").asInt()).as("each customer once, and then they stop").isEqualTo(6);
    }

    /** Nobody knows any more what the run itself moved, so nobody says so: not now, and not from what the shop has later. */
    @Test
    void whatTheLedgerSaidAtTheEndIsNeverMadeUpLater() {
        var begun = start(rush("cafe"));
        await().atMost(Duration.ofSeconds(10)).until(() -> get(begun).at("/told/paid").asInt() > 20);
        PENNYWELL.away = true;
        var run = ended(begun);
        assertThat(run.path("state").asString()).isEqualTo("done");
        assertThat(run.path("firstPaymentAt").isNull()).isFalse();
        assertThat(run.path("ledger").isNull()).as(run.toString()).isTrue();

        PENNYWELL.away = false;
        PENNYWELL.give("cafe", 12_345);
        assertThat(get(begun)).isEqualTo(run);
        assertThat(runs().path("items").get(0)).isEqualTo(run);
    }

    @Test
    void whoHasNothingLeftIsRefused() {
        PENNYWELL.give("ada", -5000);
        PENNYWELL.give("ben", -4800);
        var run = ended(start(backAndForth()));
        assertAddsUp(run, "done");
        assertThat(run.at("/told/refused").asInt()).isPositive();
        assertThat(PENNYWELL.balance("ada") + PENNYWELL.balance("ben")).isEqualTo(200);
    }

    @Test
    void oneRunAtATime() throws Exception {
        var answers = Together.run(5, i -> demo(HttpMethod.POST, RUNS, rush("cafe")));    // lasts 2 s
        assertThat(answers).extracting(a -> a.getStatusCode().value()).containsExactlyInAnyOrder(202, 409, 409, 409, 409);
        assertThat(demo(HttpMethod.POST, RUNS, backAndForth()).getBody().path("code").asString()).isEqualTo("crowd-busy");
    }

    @Test
    void itKnowsWhoItIsToPayBeforeItStarts() {
        assertThat(refusal(rush("nobody"))).isEqualTo("404 not-found");
        assertThat(refusal(rush("caf"))).as("the beginning of a handle isn't one").isEqualTo("404 not-found");
        assertThat(refusal(rush("ada"))).as("not a shop").isEqualTo("400 invalid-request");
        assertThat(refusal(Map.of("kind", "back_and_forth", "people", List.of("ada", "ada")))).isEqualTo("400 invalid-request");
        assertThat(refusal(Map.of("kind", "back_and_forth", "people", List.of("ada", "nobody")))).isEqualTo("404 not-found");
        PENNYWELL.away = true;
        assertThat(refusal(rush("cafe"))).isEqualTo("502 pennywell-unavailable");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"kind\":\"dinner\"}", "{\"kind\":\"lunch_rush\"}", "{\"kind\":\"lunch_rush\",\"shop\":\"A B\"}",
            "{\"kind\":\"lunch_rush\",\"shop\":\"cafe\",\"people\":[\"ada\",\"ben\"]}",
            "{\"kind\":\"back_and_forth\",\"people\":[\"ada\"]}", "{\"kind\":\"back_and_forth\",\"people\":[\"ada\",null]}"})
    void aRunThatIsNotOneIsRefused(String body) {
        assertThat(refusal(body)).isEqualTo("400 invalid-request");
    }

    @Test
    void aRushWhoseCustomersCannotTopUpSaysSo() {
        PENNYWELL.topUpsEnd = "needs_person";
        var run = ended(start(rush("cafe")));
        assertThat(run.path("state").asString()).isEqualTo("failed");
        assertThat(run.path("error").asString()).contains("top-up").doesNotContain("usr_");
        assertThat(run.path("ledger").isNull()).isTrue();
        assertThat(run.at("/told/payments").asInt()).isZero();
    }

    /** As after a kill: the row says a run is under way, and nobody plays it. */
    @Test
    void aRunIsOverAfterARestartAndItsTallyIsKept() {
        db.sql("""
                INSERT INTO crowd_runs (id, kind, state, shop, started_at, first_payment_at, payments, paid, paid_amount, balance_before)
                VALUES ('run_0123456789abcdefABCDEFgh', 'lunch_rush', 'paying', 'cafe', now(), now(), 9, 7, 7, 693)""").update();
        assertThat(demo(HttpMethod.POST, RUNS, backAndForth()).getStatusCode().value()).isEqualTo(409);

        crowd.run(null);

        var run = demo(HttpMethod.GET, RUNS + "/run_0123456789abcdefABCDEFgh", null).getBody();
        assertThat(run.path("state").asString()).isEqualTo("failed");
        assertThat(run.path("error").asString()).contains("restarted");
        assertThat(run.at("/told/waiting").asInt()).isEqualTo(2);
        assertThat(run.path("ledger").isNull()).as("nobody read it when the run ended").isTrue();
        db.sql("DELETE FROM crowd_runs WHERE id = 'run_0123456789abcdefABCDEFgh'").update();
    }

    @Test
    void itKeepsTheNewestTenRuns() {
        db.sql("""
                INSERT INTO crowd_runs (id, kind, state, people, started_at, ended_at)
                SELECT 'run_old' || n, 'back_and_forth', 'done', '{ada,ben}', now(), now() FROM generate_series(1, 12) n""").update();
        db.sql("SELECT nextval(pg_get_serial_sequence('crowd_runs', 'seq')) FROM generate_series(1, 5)").query().listOfRows();   // refused starts
        var newest = ended(start(backAndForth()));
        assertThat(runs().path("items").size()).isEqualTo(10);
        assertThat(runs().path("items").get(0)).isEqualTo(newest);
        assertThat(db.sql("SELECT count(*) FROM crowd_runs").query(Integer.class).single()).isEqualTo(10);
        assertThat(demo(HttpMethod.GET, RUNS + "/run_gone", null).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void mostPaymentsAskNotToBeTraced() {
        ended(start(backAndForth()));
        assertThat(PENNYWELL.traceparents).allMatch(t -> t.matches("00-[0-9a-f]{32}-[0-9a-f]{16}-0[01]"));
        assertThat(PENNYWELL.traceparents.stream().filter(t -> t.endsWith("-01")).count())
                .isLessThan(PENNYWELL.traceparents.size() / 5);
    }

    private static Map<String, Object> rush(String shop) {
        return Map.of("kind", "lunch_rush", "shop", shop);
    }

    private static Map<String, Object> backAndForth() {
        return Map.of("kind", "back_and_forth", "people", List.of("ada", "ben"));
    }

    private JsonNode start(Object run) {
        var answer = demo(HttpMethod.POST, RUNS, run);
        assertThat(answer.getStatusCode().value()).as(String.valueOf(answer.getBody())).isEqualTo(202);
        return answer.getBody();
    }

    private String refusal(Object run) {
        var answer = demo(HttpMethod.POST, RUNS, run);
        return answer.getStatusCode().value() + " " + answer.getBody().path("code").asString();
    }

    private JsonNode get(JsonNode run) {
        return demo(HttpMethod.GET, RUNS + "/" + run.path("id").asString(), null).getBody();
    }

    private JsonNode runs() {
        return demo(HttpMethod.GET, RUNS, null).getBody();
    }

    private JsonNode ended(JsonNode run) {
        await().atMost(Duration.ofSeconds(30)).until(() -> !get(run).path("endedAt").isNull());
        return get(run);
    }

    private static void assertAddsUp(JsonNode run, String state) {
        assertThat(run.path("state").asString()).as(run.toString()).isEqualTo(state);
        var told = run.path("told");
        assertThat(told.path("payments").asInt()).isEqualTo(told.path("paid").asInt() + told.path("refused").asInt()
                + told.path("failed").asInt() + told.path("waiting").asInt() + told.path("givenUp").asInt());
        assertThat(run.at("/ledger/agrees").asBoolean()).as(run.toString()).isTrue();
    }
}
