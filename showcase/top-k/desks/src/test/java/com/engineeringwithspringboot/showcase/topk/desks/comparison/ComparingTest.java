package com.engineeringwithspringboot.showcase.topk.desks.comparison;

import static com.engineeringwithspringboot.showcase.topk.desks.support.Patience.await;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.desks.books.Books;
import com.engineeringwithspringboot.showcase.topk.desks.books.Loan;
import com.engineeringwithspringboot.showcase.topk.desks.support.App;
import com.engineeringwithspringboot.showcase.topk.desks.support.FakeDueslip;
import com.engineeringwithspringboot.showcase.topk.desks.support.Postgres;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Comparing the books. It has to say "the same" only when it is, so most of this is about Dueslip getting it wrong. */
class ComparingTest {

    private static final int TITLES = 600;

    private final String database = Postgres.fresh();
    private FakeDueslip dueslip;
    private App app;

    @BeforeEach
    void open() throws IOException {
        dueslip = new FakeDueslip(Files.readAllLines(Path.of("../contracts/data/opening.csv")).stream().skip(1)
                .map(line -> line.split(",")).collect(Collectors.toMap(line -> line[0], line -> Long.valueOf(line[1]))));
    }

    @AfterEach
    void close() {
        if (app != null) {
            app.close();
        }
        dueslip.close();
    }

    @Test
    void theSameAndLendingGoesOnAsBefore() {
        start();
        app.press("PUT", "/api/demo/lending", "{\"loansPerSecond\":1000}");
        app.press("POST", "/api/demo/lost-answers", "{\"count\":5}");
        await().until(() -> app.standing().at("/loans/handedIn").asInt() > 1_000);

        var compared = compare();

        assertThat(compared.get("status").asString()).isEqualTo("done");
        assertThat(compared.get("reason").isNull()).isTrue();
        assertThat(compared.get("toHandIn").asInt()).as("everything that could be handed in was").isZero();
        assertThat(compared.get("countedUpTo").asString()).matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}Z");
        assertThat(compared.get("windows").valueStream().map(w -> w.get("window").asString())).containsExactly("ever", "today", "this-month");
        for (var window : compared.get("windows")) {
            assertThat(window.get("titlesCompared").asInt()).isEqualTo(TITLES);
            assertThat(window.get("titlesNotListed").asInt()).isZero();
            assertThat(window.get("differ").asInt()).as(window.toString()).isZero();
            assertThat(window.get("handedIn").asLong()).isEqualTo(window.get("counted").asLong()).isGreaterThan(1_000);
        }
        assertThat(window(compared, "ever").get("counted").asLong() - window(compared, "today").get("counted").asLong()).isGreaterThanOrEqualTo(278_673);
        int then = app.standing().at("/loans/lent").asInt();
        await().until(() -> app.standing().at("/loans/lent").asInt() > then);
    }

    /** One loan more or less, of one title, in one window. */
    @Test
    void oneLoanOfDifferenceShows() {
        start();
        lend("desk-01", loans("hw-0001", 10));
        dueslip.mistakes.put("ever hw-0001", -1L);
        dueslip.mistakes.put("today hw-0002", 1L);

        var compared = compare();

        assertThat(compared.get("status").asString()).isEqualTo("done");
        assertThat(window(compared, "ever").get("differing").toString()).isEqualTo("[{\"titleId\":\"hw-0001\",\"handedIn\":180,\"counted\":179}]");
        assertThat(window(compared, "ever").get("handedIn").asLong() - window(compared, "ever").get("counted").asLong()).isEqualTo(1);
        assertThat(window(compared, "today").get("differing").toString()).isEqualTo("[{\"titleId\":\"hw-0002\",\"handedIn\":0,\"counted\":1}]");
        assertThat(window(compared, "this-month").get("differ").asInt()).isZero();
    }

    /** The mistake that matters most: a request whose answer got lost, counted twice. */
    @Test
    void aRepeatThatCountsTwiceShows() {
        dueslip.countsRepeats = true;
        start();
        app.press("POST", "/api/demo/lost-answers", "{\"count\":1}");
        lend("desk-01", loans("hw-0003", 4));

        assertThat(window(compare(), "ever").get("differing").toString()).isEqualTo("[{\"titleId\":\"hw-0003\",\"handedIn\":355,\"counted\":359}]");
    }

    /** Answered with 202 and never counted. */
    @Test
    void aRequestThatWasAcceptedAndLostShows() {
        start();
        lend("desk-01", loans("hw-0001", 3));
        await().until(() -> app.standing().at("/loans/handedIn").asInt() == 3);
        dueslip.mistakes.putAll(Map.of("ever hw-0001", -3L, "today hw-0001", -3L, "this-month hw-0001", -3L));

        assertThat(compare().get("windows")).allSatisfy(window -> assertThat(window.get("differ").asInt()).isEqualTo(1));
    }

    /** A loan of the day before yesterday is in ever, not in today; the bounds are the board's. */
    @Test
    void eachLoanCountsInTheBoardsOwnWindows() {
        start();
        lend("desk-01", List.of(new Loan("hw-0001", Instant.now().minus(49, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS)), loans("hw-0001", 1).getFirst()));

        var compared = compare();

        assertThat(window(compared, "today").get("handedIn").asInt()).isEqualTo(1);
        assertThat(window(compared, "ever").get("handedIn").asInt()).isEqualTo(278_675);
        assertThat(compared.get("windows")).allSatisfy(window -> assertThat(window.get("differ").asInt()).isZero());
    }

    /** Published just before midnight and read just after: the board's today is yesterday, and so is the books'. */
    @Test
    void aBoardThatIsStillOnYesterday() {
        start();
        var yesterday = Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MILLIS);
        dueslip.publishedAt = yesterday;
        lend("desk-01", List.of(new Loan("hw-0001", yesterday), new Loan("hw-0001", yesterday), loans("hw-0002", 1).getFirst()));

        var compared = compare();

        assertThat(window(compared, "today").get("handedIn").asInt()).as("yesterday's two, and not today's").isEqualTo(2);
        assertThat(compared.get("windows")).allSatisfy(window -> assertThat(window.get("differ").asInt()).as(window.toString()).isZero());
    }

    /** In London's summer a day and a month begin at 23:00 UTC. A loan on each side of each bound, each of a title of its own. */
    @Test
    void aBoardInSummerTime() {
        start();
        dueslip.zone = ZoneId.of("Europe/London");
        dueslip.publishedAt = Instant.parse("2026-07-15T12:00:00Z");
        lend("desk-01", Stream.of("hw-0001 2026-06-30T22:59:59.999Z", "hw-0002 2026-06-30T23:00:00Z", "hw-0003 2026-07-14T22:59:59.999Z",
                "hw-0004 2026-07-14T23:00:00Z", "hw-0005 2026-07-15T22:59:59.999Z", "hw-0006 2026-07-15T23:00:00Z")
                .map(loan -> loan.split(" ")).map(loan -> new Loan(loan[0], Instant.parse(loan[1]))).toList());

        var compared = compare();

        assertThat(window(compared, "today").get("handedIn").asInt()).as("the fourth and the fifth").isEqualTo(2);
        assertThat(window(compared, "this-month").get("handedIn").asInt()).as("all but the first").isEqualTo(5);
        assertThat(compared.get("windows")).allSatisfy(window -> assertThat(window.get("differ").asInt()).as(window.toString()).isZero());
    }

    /** With a thousand titles of others in front, the board says nothing about most of ours today. */
    @Test
    void whatIsNotListedIsCountedAsNotCompared() {
        IntStream.range(0, 1_000).forEach(i -> dueslip.others.put("qa-" + i, 50L));
        start();
        lend("desk-01", loans("hw-0001", 60));

        var today = window(compare(), "today");

        assertThat(today.get("titlesCompared").asInt()).isEqualTo(1);
        assertThat(today.get("titlesNotListed").asInt()).isEqualTo(599);
        assertThat(today.get("handedIn").asInt()).isEqualTo(60);
        assertThat(today.get("differ").asInt()).isZero();
    }

    /** What was lent and never sent is in neither, and is said. */
    @Test
    void theVansLoansAreStillToBeHandedIn() {
        start();
        app.press("PUT", "/api/demo/van", "{\"outOfReach\":true}");
        lend("van-1", loans("hw-0002", 220));
        lend("desk-01", loans("hw-0001", 5));

        var compared = compare();

        assertThat(compared.get("status").asString()).isEqualTo("done");
        assertThat(compared.get("toHandIn").asInt()).isEqualTo(220);
        assertThat(window(compared, "today").get("handedIn").asInt()).isEqualTo(5);
        assertThat(window(compared, "ever").get("differ").asInt()).isZero();
    }

    /** The van comes back in the middle of it: its loans wait until the books have been compared, or they would be in one and not in the other. */
    @Test
    void nobodyBeginsToHandInMeanwhile() {
        start();
        app.press("PUT", "/api/demo/van", "{\"outOfReach\":true}");
        lend("van-1", loans("hw-0002", 700));
        lend("desk-01", loans("hw-0001", 5));
        dueslip.stuckAt = Instant.EPOCH;
        app.press("POST", "/api/demo/comparison", null);
        await().until(() -> app.standing().at("/loans/handedIn").asInt() == 5);
        await().pollDelay(Duration.ofMillis(500)).until(() -> true);                         // the boards are being asked by now

        app.press("PUT", "/api/demo/van", "{\"outOfReach\":false}");
        await().pollDelay(Duration.ofMillis(500)).until(() -> true);
        assertThat(dueslip.with(r -> r.desk().equals("van-1"))).isEmpty();
        dueslip.stuckAt = null;

        await().until(() -> !app.standing().at("/comparison/status").asString().equals("running"));
        var compared = app.standing().get("comparison");
        assertThat(compared.get("toHandIn").asInt()).isEqualTo(700);
        assertThat(window(compared, "ever").get("differ").asInt()).isZero();
        await().until(() -> app.standing().at("/loans/toHandIn").asInt() == 0);
    }

    /** Behind a cut line a request that was sent can't be settled: said at once, not after the minute. */
    @Test
    void aCutLineWithSentRequestsIsUnsettledAtOnce() {
        dueslip.mood = (request, arrival) -> -1;                                              // counted, and nobody at the desk knows
        start("DESKS_RETRY_FIRST=30s", "DESKS_RETRY_MOST=30s", "desks.settle-within=60s");
        lend("desk-01", loans("hw-0001", 5));
        await().until(() -> dueslip.counted() == 5);
        app.press("PUT", "/api/demo/line", "{\"cut\":true}");

        var compared = compare();

        assertThat(compared.get("status").asString()).isEqualTo("failed");
        assertThat(compared.get("reason").asString()).isEqualTo("unsettled");
        assertThat(compared.get("windows")).isEmpty();
        assertThat(compared.get("toHandIn").asInt()).isEqualTo(5);
        dueslip.mood = (request, arrival) -> null;
        app.press("PUT", "/api/demo/line", "{\"cut\":false}");
        await().until(() -> app.standing().at("/loans/toHandIn").asInt() == 0);
        assertThat(window(compare(), "ever").get("differ").asInt()).as("afterwards").isZero();
    }

    /** A cut line and nothing sent: what is behind it was never seen by anybody, so the rest can be compared. */
    @Test
    void aCutLineWithoutSentRequestsIsNoObstacle() {
        start();
        app.press("PUT", "/api/demo/line", "{\"cut\":true}");
        lend("desk-01", loans("hw-0001", 5));

        var compared = compare();

        assertThat(compared.get("status").asString()).isEqualTo("done");
        assertThat(compared.get("toHandIn").asInt()).isEqualTo(5);
        assertThat(window(compared, "ever").get("differ").asInt()).isZero();
        assertThat(dueslip.requests).isEmpty();
    }

    @Test
    void whatNeverSettlesIsUnsettledInTheEnd() {
        dueslip.mood = (request, arrival) -> 503;
        start("desks.settle-within=1s");
        lend("desk-01", loans("hw-0001", 5));

        assertThat(compare().get("reason").asString()).isEqualTo("unsettled");
    }

    /** It never compares with a board that hasn't got that far. */
    @Test
    void aBoardThatStandsStillIsNotCountedYet() {
        start("desks.counted-within=1s");
        lend("desk-01", loans("hw-0001", 5));
        await().until(() -> app.standing().at("/loans/handedIn").asInt() == 5);
        dueslip.stuckAt = Instant.now().minusSeconds(5);
        assertThat(compare().get("reason").asString()).isEqualTo("not-counted-yet");
        dueslip.stuckAt = null;
        dueslip.boardsAway = true;
        assertThat(compare().get("reason").asString()).isEqualTo("not-counted-yet");
    }

    @Test
    void oneAtATimeAndNobodyLendsMeanwhile() {
        start("desks.counted-within=30s");
        app.press("PUT", "/api/demo/lending", "{\"loansPerSecond\":500}");
        await().until(() -> app.standing().at("/loans/handedIn").asInt() > 100);
        dueslip.stuckAt = Instant.EPOCH;
        var first = app.press("POST", "/api/demo/comparison", null).get("comparison");
        assertThat(first.get("status").asString()).isEqualTo("running");
        var second = app.ask("POST", "/api/demo/comparison", null, App.TOKEN);
        assertThat(second.statusCode()).isEqualTo(409);
        assertThat(second.body()).contains("\"code\":\"comparison-running\"");

        await().until(() -> app.standing().at("/loans/toHandIn").asInt() == 0);
        var still = app.standing().at("/loans/lent").asInt();
        await().pollDelay(Duration.ofMillis(600)).until(() -> true);
        assertThat(app.standing().at("/loans/lent").asInt()).isEqualTo(still);
        assertThat(app.standing().at("/lending/loansPerSecond").asInt()).isEqualTo(500);

        dueslip.stuckAt = null;
        await().until(() -> !app.standing().at("/comparison/status").asString().equals("running"));
        assertThat(app.standing().at("/comparison/id").asInt()).isEqualTo(first.get("id").asInt());
        assertThat(window(app.standing().get("comparison"), "ever").get("differ").asInt()).isZero();
    }

    /** Postgres goes away and comes back in the middle of it. */
    @Test
    void theBooksMayBeAwayForAMoment() {
        start();
        lend("desk-01", loans("hw-0001", 5));
        dueslip.stuckAt = Instant.EPOCH;
        app.press("POST", "/api/demo/comparison", null);
        Postgres.close(database);
        dueslip.stuckAt = null;
        await().pollDelay(Duration.ofMillis(500)).until(() -> true);
        Postgres.open(database);

        await().atMost(Duration.ofSeconds(15)).until(() -> {
            var answer = app.ask("GET", "/api/demo/desks", null, App.TOKEN);
            return answer.statusCode() == 200 && App.JSON.readTree(answer.body()).at("/comparison/status").asString().equals("done");
        });
        assertThat(window(app.standing().get("comparison"), "ever").get("differ").asInt()).isZero();
    }

    private void start(String... more) {
        app = App.on(database, dueslip, more);
        await().until(() -> app.standing().get("ready").asBoolean());
    }

    private JsonNode compare() {
        int id = app.press("POST", "/api/demo/comparison", null).at("/comparison/id").asInt();
        await().atMost(Duration.ofSeconds(15)).until(() -> !app.standing().at("/comparison/status").asString().equals("running"));
        var compared = app.standing().get("comparison");
        assertThat(compared.get("id").asInt()).isEqualTo(id);
        return compared;
    }

    private static JsonNode window(JsonNode compared, String name) {
        return compared.get("windows").valueStream().filter(w -> w.get("window").asString().equals(name)).findFirst().orElseThrow();
    }

    private void lend(String desk, List<Loan> loans) {
        app.context.getBean(Books.class).lend(Map.of(desk, loans));
    }

    private static List<Loan> loans(String title, int count) {
        var now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        return IntStream.range(0, count).mapToObj(i -> new Loan(title, now)).toList();
    }
}
