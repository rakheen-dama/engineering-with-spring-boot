package com.engineeringwithspringboot.showcase.topk.desks.handingin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.desks.books.Books;
import com.engineeringwithspringboot.showcase.topk.desks.books.Loan;
import com.engineeringwithspringboot.showcase.topk.desks.support.App;
import com.engineeringwithspringboot.showcase.topk.desks.support.FakeDueslip;
import com.engineeringwithspringboot.showcase.topk.desks.support.FakeDueslip.Request;
import com.engineeringwithspringboot.showcase.topk.desks.support.Postgres;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/** What a desk does with a sealed request until it has its 202 (contracts/stand-in.md, "Lending" and "The buttons"). */
@ExtendWith(OutputCaptureExtension.class)
class HandingInTest {

    private static final Instant NOON = Instant.parse("2026-12-30T12:00:00Z");

    private final String database = Postgres.fresh();
    private final FakeDueslip dueslip = new FakeDueslip(Map.of());
    private App app;

    @AfterEach
    void close() {
        if (app != null) {
            app.close();
        }
        dueslip.close();
    }

    @Test
    void aLoanIsHandedInOnce() {
        start();
        lend("desk-07", loans(3));

        settled(3);
        assertThat(dueslip.requests).singleElement().satisfies(request -> {
            assertThat(request.desk()).isEqualTo("desk-07");
            assertThat(request.key()).matches("[A-Za-z0-9_.:-]{1,64}");
            assertThat(request.body()).startsWith("{\"loans\":[{\"titleId\":\"t-0\",\"loanedAt\":\"2026-12-30T12:00:00.000Z\"}");
        });
        assertThat(app.standing().at("/requests/repeated").asInt()).isZero();
    }

    /** The answer came and got lost: the desk knows nothing, asks again with the same bytes, and Dueslip counts once. */
    @Test
    void lostAnswersMakeRepeatsThatAreTheSameToTheByte() {
        start();
        assertThat(app.press("POST", "/api/demo/lost-answers", "{\"count\":3}").get("answersToLose").asInt()).isEqualTo(3);
        lend("desk-01", loans(20));

        settled(20);
        assertThat(dueslip.requests).hasSize(4);
        assertThat(dueslip.requests.stream().map(r -> r.key() + r.body()).distinct()).hasSize(1);
        assertThat(dueslip.counted()).isEqualTo(20);
        var standing = app.standing();
        assertThat(standing.get("answersToLose").asInt()).isZero();
        assertThat(standing.at("/requests/repeated").asInt()).as("one request, sent more than once").isEqualTo(1);
    }

    /** 0: the line breaks before, -1: after everything was recorded. */
    @ParameterizedTest
    @ValueSource(ints = {0, -1, 404, 408, 429, 500, 502, 503, 504, 200})
    void anythingElseIsAskedAgain(int status) {
        dueslip.mood = (request, arrival) -> arrival <= 3 ? status : null;
        start();
        lend("desk-01", loans(5));

        settled(5);
        assertThat(dueslip.requests).hasSize(4);
        assertThat(dueslip.requests.stream().map(r -> r.key() + r.body()).distinct()).hasSize(1);
        assertThat(dueslip.counted()).isEqualTo(5);
        assertPause(dueslip.requests.get(0), dueslip.requests.get(1), 100);
        assertPause(dueslip.requests.get(1), dueslip.requests.get(2), 200);
        assertPause(dueslip.requests.get(2), dueslip.requests.get(3), 400);
    }

    /** Neither sent again nor split; the desk goes on with the next one, and the loans stay in the books as not handed in. */
    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 413, 415, 422})
    void aRefusedRequestIsTheOffices(int status, CapturedOutput log) {
        dueslip.mood = (request, arrival) -> arrival == 1 ? status : null;
        start();
        lend("desk-01", loans(5));
        await().until(() -> !dueslip.requests.isEmpty() && standing("/requests/waiting") == 0);
        lend("desk-01", loans(2));

        await().until(() -> standing("/loans/handedIn") == 2);
        assertThat(dueslip.requests).hasSize(2);
        assertThat(standing("/loans/toHandIn")).isEqualTo(5);
        assertThat(log.getAll()).contains("a request of 5 loans was refused, " + status + " a-code");
    }

    /** While one is waiting a desk goes on collecting. Then: 500 at most in each, the oldest first, never two at once. */
    @Test
    void oneAtATimeAndTheOldestFirst() {
        dueslip.mood = (request, arrival) -> 503;
        start();
        var all = loans(1_250);
        lend("desk-01", all.subList(0, 10));
        for (int from = 10; from < 1_250; from += 310) {
            lend("desk-01", all.subList(from, from + 310));
        }
        await().until(() -> !dueslip.requests.isEmpty());
        assertThat(standing("/requests/waiting")).as("nothing new is sealed").isEqualTo(1);
        assertThat(standing("/loans/toHandIn")).isEqualTo(1_250);

        dueslip.mood = (request, arrival) -> null;
        settled(1_250);
        var bodies = dueslip.requests.stream().map(Request::body).distinct().toList();
        assertThat(bodies.stream().map(body -> App.JSON.readTree(body).get("loans").size())).containsExactly(10, 500, 500, 240);
        assertThat(bodies.stream().flatMap(body -> App.JSON.readTree(body).get("loans").valueStream()).map(loan -> loan.get("titleId").asString()))
                .containsExactlyElementsOf(all.stream().map(Loan::titleId).toList());
        assertThat(dueslip.mostAtOnceForOneDesk).hasValue(1);
    }

    /** Stopped while nobody knows whether a request was taken: after the start it is still the same one, key and all. */
    @Test
    void aRestartChangesNoRequest() {
        dueslip.mood = (request, arrival) -> -1;                                      // recorded, and the answer never comes
        start();
        lend("desk-01", loans(40));
        lend("van-1", loans(7));
        await().until(() -> dueslip.requests.stream().map(Request::desk).distinct().count() == 2);
        app.close();
        dueslip.mood = (request, arrival) -> null;

        start();
        settled(47);
        assertThat(dueslip.requests.stream().map(r -> r.desk() + r.key() + r.body()).distinct()).hasSize(2);
        assertThat(dueslip.counted()).isEqualTo(47);
    }

    @Test
    void theVanOutOfReachLendsOnAndHandsInWhenItIsBack() {
        start();
        assertThat(app.press("PUT", "/api/demo/van", "{\"outOfReach\":true}").at("/van/outOfReach").asBoolean()).isTrue();
        lend("van-1", loans(600));
        lend("van-1", loans(600));
        lend("desk-01", loans(3));

        await().until(() -> standing("/loans/handedIn") == 3);
        assertThat(standing("/van/loansOnBoard")).isEqualTo(1_200);
        assertThat(dueslip.with(r -> r.desk().equals("van-1"))).isEmpty();

        app.press("PUT", "/api/demo/van", "{\"outOfReach\":false}");
        settled(1_203);
        assertThat(standing("/van/loansOnBoard")).isZero();
    }

    /** Nobody sends anything; reconnected, all begin at the same moment, also those whose next try was far away. */
    @Test
    void theLineIsCutForEverybodyAndComesBackForEverybody() {
        dueslip.mood = (request, arrival) -> 503;
        start("DESKS_RETRY_FIRST=60s", "DESKS_RETRY_MOST=60s");
        var half = IntStream.rangeClosed(1, 20).mapToObj("desk-%02d"::formatted).toList();
        half.forEach(desk -> lend(desk, loans(2)));
        await().until(() -> dueslip.requests.size() == 20);                           // and wait a minute now
        app.press("PUT", "/api/demo/line", "{\"cut\":true}");
        IntStream.rangeClosed(21, 40).mapToObj("desk-%02d"::formatted).forEach(desk -> lend(desk, loans(2)));
        await().pollDelay(Duration.ofMillis(500)).until(() -> standing("/requests/waiting") == 40);
        assertThat(dueslip.requests).as("nobody sends").hasSize(20);
        dueslip.mood = (request, arrival) -> null;

        assertThat(app.press("PUT", "/api/demo/line", "{\"cut\":false}").at("/line/cut").asBoolean()).isFalse();
        await().atMost(Duration.ofSeconds(10)).until(() -> dueslip.requests.size() == 60);
        settled(80);
        var again = dueslip.requests.subList(20, 60).stream().map(Request::at).sorted().toList();
        assertThat(Duration.between(again.getFirst(), again.getLast())).isLessThan(Duration.ofSeconds(3));
    }

    /** The desk got its 202 and couldn't write it down. It asks again, and nothing counts twice. */
    @Test
    void whatCouldNotBeWrittenDownIsAskedAgain(CapturedOutput log) {
        dueslip.mood = (request, arrival) -> {
            if (arrival == 1) {
                Postgres.close(database);
            }
            return null;
        };
        start();
        lend("desk-01", loans(9));
        await().until(() -> dueslip.requests.size() >= 2);
        assertThat(app.ask("GET", "/api/demo/desks", null, App.TOKEN).statusCode()).isEqualTo(503);
        assertThat(app.ask("PUT", "/api/demo/line", "{\"cut\":true}", App.TOKEN).statusCode()).isEqualTo(503);

        Postgres.open(database);
        await().atMost(Duration.ofSeconds(10)).until(() -> app.ask("GET", "/api/demo/desks", null, App.TOKEN).statusCode() == 200);
        settled(9);
        assertThat(app.standing().at("/line/cut").asBoolean()).as("what was answered 503 wasn't done").isFalse();
        assertThat(dueslip.counted()).isEqualTo(9);
        assertThat(log.getAll().lines().filter(line -> line.contains("database is"))).as("gone, back").hasSize(2);
        assertThat(log.getAll()).doesNotContain("\tat ");
    }

    /** contracts/desk-pass.md: never in a log. Nor is it in an answer. */
    @Test
    void thePassIsNowhere(CapturedOutput log) {
        dueslip.mood = (request, arrival) -> List.of(0, 503, 401).get(Math.min(arrival, 3) - 1);
        start("logging.level.com.engineeringwithspringboot=DEBUG");
        lend("desk-01", loans(1));
        await().until(() -> dueslip.requests.size() == 3 && standing("/requests/waiting") == 0);

        var pass = dueslip.requests.getFirst().pass();
        assertThat(pass).startsWith("desk-01.");
        assertThat(log.getAll() + app.standing()).contains("refused").doesNotContain(pass.substring(8), "test-key-of-the-passes", App.TOKEN);
    }

    @Test
    void lendsAtThePaceItIsTold() {
        start();
        var asked = Instant.now();
        app.press("PUT", "/api/demo/lending", "{\"loansPerSecond\":2000}");
        await().until(() -> standing("/loans/lent") > 4_000);
        var standing = app.press("PUT", "/api/demo/lending", "{\"loansPerSecond\":0}");
        var lent = standing("/loans/lent");
        double seconds = Duration.between(asked, Instant.now()).toMillis() / 1000.0;

        assertThat(standing.at("/lending/loansPerSecond").asInt()).isZero();
        assertThat(lent / seconds).as("a second").isBetween(1_000.0, 2_100.0);
        await().until(() -> standing("/loans/toHandIn") == 0);
        assertThat(standing("/loans/lent")).isBetween(lent, lent + 500);
        assertThat(dueslip.counted()).isEqualTo((int) standing("/loans/lent"));
        assertThat(dueslip.requests.stream().map(Request::desk).distinct()).hasSize(41);
        assertThat(dueslip.requests).flatExtracting(r -> App.JSON.readTree(r.body()).get("loans").valueStream().map(HandingInTest::loanedAt).toList())
                .allSatisfy(at -> assertThat(at).isBetween(asked.minusMillis(1), Instant.now()));
    }

    private static Instant loanedAt(JsonNode loan) {
        return Instant.parse(loan.get("loanedAt").asString());
    }

    private void start(String... more) {
        app = App.on(database, dueslip, more);
        await().until(() -> app.ask("GET", "/api/demo/desks", null, App.TOKEN).statusCode() == 200 && app.standing().get("ready").asBoolean());
    }

    private void lend(String desk, List<Loan> loans) {
        app.context.getBean(Books.class).lend(Map.of(desk, loans));
    }

    private long standing(String what) {
        return app.standing().at(what).asLong();
    }

    private void settled(int handedIn) {
        await().atMost(Duration.ofSeconds(10)).until(() -> standing("/loans/handedIn") == handedIn && standing("/loans/toHandIn") == 0);
        assertThat(standing("/requests/waiting")).isZero();
    }

    private static List<Loan> loans(int count) {
        return IntStream.range(0, count).mapToObj(i -> new Loan("t-" + i, NOON.plusMillis(i))).toList();
    }

    private static void assertPause(Request before, Request after, int millis) {
        assertThat(Duration.between(before.at(), after.at())).isGreaterThanOrEqualTo(Duration.ofMillis(millis - 5));
    }
}
