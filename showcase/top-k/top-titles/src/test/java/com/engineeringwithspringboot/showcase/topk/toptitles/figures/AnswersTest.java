package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.Api;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.App;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Contract;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Counter;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Redis;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** The records of contracts/examples go in through Kafka, and its answers come out. */
class AnswersTest {

    private static final Redis REDIS = Redis.started();
    private static final long REVISION = 184_233;

    private final Counter counter = Counter.ready();
    private final TestClock clock = new TestClock("2026-12-30T14:07:42.500Z");
    private App app;

    @BeforeEach
    void start() {
        REDIS.commands().flushall();
        app = new App(clock, counter.and(REDIS));
    }

    @AfterEach
    void stop() {
        app.close();
    }

    private void given(List<ProducerRecord<String, String>> records) {
        counter.send(records);
        app.awaitReady();
        app.awaitRevision("ever", REVISION);
    }

    /** The examples, whole, and the other day sheet that the list names. */
    private List<ProducerRecord<String, String>> examples() {
        var records = new ArrayList<ProducerRecord<String, String>>();
        records.add(counter.record("sheet:day:" + Counter.DAY, 184_201, json("sheet-record")));
        records.add(counter.record("board:last-60-minutes", REVISION, json("board-record")));
        records.add(counter.record("board:today", REVISION, Counter.board("today", REVISION)));
        records.add(counter.record("board:this-month", REVISION, Counter.board("this-month", REVISION)));
        records.add(counter.record("sheets", REVISION, json("sheets-record")));
        records.add(counter.record("counting", REVISION, json("counting-record")));
        records.add(counter.record("sheet:day:2026-12-22", 183_950, Counter.sheet(183_950).put("id", "2026-12-22").put("status", "final")));
        records.add(counter.record("board:ever", REVISION, json("board-ever-record")));
        return records;
    }

    private static JsonNode json(String example) {
        return Api.JSON.readTree(Contract.example(example));
    }

    private Api.Reply fits(String path, String contractPath) {
        var reply = app.api.get(path);
        Contract.fits("get", contractPath, reply);
        return reply;
    }

    @Test
    void theContractsExamples() {
        given(examples());
        assertThat(fits("/v1/board/last-60-minutes", "/v1/board/{window}").body()).isEqualTo(json("board"));
        assertThat(fits("/v1/sheets", "/v1/sheets").body()).isEqualTo(json("sheets"));
        assertThat(fits("/v1/sheets/day/" + Counter.DAY, "/v1/sheets/{kind}/{id}").body()).isEqualTo(json("sheet"));
        assertThat(fits("/api/counting", "/api/counting").body()).isEqualTo(json("counting"));
        var ever = fits("/v1/board/ever", "/v1/board/{window}").body();
        assertThat(ever.required("start").isNull() && ever.required("end").isNull()).isTrue();
    }

    /** Also what the example has no record for: third today, ninth this month, and too far down for ever. */
    @Test
    void theContractsTitle() {
        var records = examples();
        records.add(1, counter.record("sheet:day:2026-12-29", 184_202, Counter.withTitles(Counter.sheet(184_202), 1, "hw-0112", "201")));
        records.add(2, counter.record("sheet:day:2026-12-28", 184_201, Counter.sheet(184_201).put("id", "2026-12-28").set("titles", Api.JSON.createArrayNode())));
        records.set(4, counter.record("board:today", REVISION, bounds(Counter.withTitles(Counter.board("today", REVISION), 2, "hw-0112", "190"),
                "2026-12-30T00:00:00.000Z", "2026-12-31T00:00:00.000Z")));
        records.set(5, counter.record("board:this-month", REVISION, bounds(Counter.withTitles(Counter.board("this-month", REVISION), 8, "hw-0112", "2210"),
                "2026-12-01T00:00:00.000Z", "2027-01-01T00:00:00.000Z")));
        var list = Counter.list(REVISION, 184_202);
        var sheets = (ArrayNode) list.required("sheets");
        sheets.set(2, ((ObjectNode) sheets.get(1).deepCopy()).put("id", "2026-12-28").put("revision", 184_201));
        records.set(6, counter.record("sheets", REVISION, list));
        records.set(9, counter.record("board:ever", REVISION, Counter.withTitles((ObjectNode) json("board-ever-record"), 1_000)));
        given(records);
        assertThat(fits("/v1/titles/hw-0112", "/v1/titles/{titleId}").body()).isEqualTo(json("title"));
    }

    private static JsonNode bounds(ObjectNode board, String start, String end) {
        return board.put("start", start).put("end", end);
    }

    @Test
    void aTitleNobodyHasLentAndOneThatIsntInTheCatalogue() {
        given(examples());
        var nobody = fits("/v1/titles/hw-0600", "/v1/titles/{titleId}").body();
        assertThat(nobody.required("title").asString()).isNotEmpty();
        nobody.required("windows").forEach(window -> {
            assertThat(window.required("rank").isNull()).isTrue();
            assertThat(window.required("loans").asLong(-1)).as("fewer than 1,000 are listed").isZero();
        });
        var unknown = fits("/v1/titles/qa-1-a", "/v1/titles/{titleId}").body();
        assertThat(unknown.required("title").isNull() && unknown.required("author").isNull()).isTrue();
        assertThat(unknown.required("windows").get(0).required("rank").asInt()).isEqualTo(3);
        assertThat(fits("/v1/titles/A_b.c:d-9", "/v1/titles/{titleId}").status()).isEqualTo(200);
    }

    /** {@code countedUpTo} is the oldest of the four boards'; the state goes by the list. */
    @Test
    void aTitlesTimes() {
        var records = examples();
        records.set(2, counter.record("board:today", REVISION, Counter.board("today", REVISION).put("countedUpTo", "2026-12-30T14:07:01.000Z")));
        given(records);
        var title = app.api.get("/v1/titles/hw-0112").body();
        assertThat(title.required("countedUpTo").asString()).isEqualTo("2026-12-30T14:07:01.000Z");
        assertThat(title.required("state").asString()).isEqualTo("live");
    }

    /** The list names a newer revision: then nothing says that the sheet at hand still holds, and it keeps its own times. */
    @Test
    void aSheetThatIsntTheOneInTheList() {
        var records = examples();
        records.set(4, counter.record("sheets", REVISION, Counter.list(REVISION, REVISION)));
        given(records);
        var sheet = fits("/v1/sheets/day/" + Counter.DAY, "/v1/sheets/{kind}/{id}").body();
        assertThat(sheet.required("revision").asLong()).isEqualTo(184_201);
        assertThat(sheet.required("countedUpTo").asString()).isEqualTo("2026-12-30T14:06:35.850Z");
        assertThat(sheet.required("computedAt").asString()).isEqualTo("2026-12-30T14:06:38.100Z");
        assertThat(sheet.required("state").asString()).as("the list's").isEqualTo("live");
    }

    @Test
    void howMany() {
        var records = examples();
        records.set(2, counter.record("board:today", REVISION, Counter.withTitles(Counter.board("today", REVISION), 1_000)));
        given(records);
        assertThat(app.api.board("today").body().required("titles")).hasSize(100);
        assertThat(app.api.get("/v1/board/today?limit=1000&unknown=1").body().required("titles")).hasSize(1_000);
        var one = app.api.get("/v1/board/today?limit=1").body();
        assertThat(one.required("titles")).hasSize(1);
        assertThat(one.required("loans").asLong()).as("all of the window's").isEqualTo(REVISION);
        assertThat(app.api.get("/v1/sheets/day/" + Counter.DAY + "?limit=2").body().required("titles")).hasSize(2);
        for (var bad : List.of("0", "1001", "-1", "secret", "1.5", "99999999999")) {
            for (var path : List.of("/v1/board/today", "/v1/sheets/day/" + Counter.DAY)) {
                var refused = app.api.get(path + "?limit=" + bad);
                App.isProblem(refused, 400, "invalid-request");
                assertThat(refused.body().required("errors").get(0).required("field").asString()).isEqualTo("limit");
                assertThat(refused.text()).doesNotContain("secret", "99999");
            }
        }
    }

    @Test
    void whatIsntThere() {
        given(examples());
        for (var path : List.of("/v1/board/yesterday", "/v1/board/TODAY", "/v1/board", "/v1/board/today/", "/v1/sheets/day/2026-12-28", "/v1/sheets/week/2026-12-29",
                "/v1/sheets/hour/" + Counter.DAY, "/v1/sheets/day/" + "x".repeat(300), "/v1/sheets/day", "/v1/sheets/day/2026-12-28/csv", "/v1/titles")) {
            App.isProblem(app.api.get(path), 404, "not-found");
        }
        App.isProblem(app.api.get("/v1/sheets/hour/2026-12-30T13Z"), 503, "figures-unavailable");       // in the list, but it didn't come
        for (var id : List.of("-x", "a".repeat(65), "a,b", "a~b")) {
            var refused = app.api.get("/v1/titles/" + id);
            App.isProblem(refused, 400, "invalid-request");
            assertThat(refused.body().required("errors").get(0).required("field").asString()).isEqualTo("titleId");
            assertThat(refused.text()).doesNotContain(id);
        }
        App.isProblem(app.api.send("POST", App.TOKEN, "/v1/board/today", "{}", "Content-Type", "application/json"), 405, "method-not-allowed");
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/csv", "text/html", "*/*", "nonsense"})
    void whateverAcceptSays(String accept) {
        given(examples());
        assertThat(app.api.send("GET", App.TOKEN, "/v1/board/today", null, "Accept", accept).body().required("window").asString()).isEqualTo("today");
        App.isProblem(app.api.send("GET", App.TOKEN, "/v1/sheets/day/2020-01-01/csv", null, "Accept", accept), 404, "not-found");
        var csv = app.api.send("GET", App.TOKEN, "/v1/sheets/day/" + Counter.DAY + "/csv", null, "Accept", accept);
        assertThat(csv.headers().firstValue("Content-Type")).contains("text/csv;charset=UTF-8");
    }

    @Test
    void aSheetAsAFile() {
        var records = examples();
        records.set(0, counter.record("sheet:day:" + Counter.DAY, 184_201, Counter.withTitles((ObjectNode) json("sheet-record"), 0,
                "hw-0006", "12", "hw-0112", "9", "qa-1-a", "1")));
        given(records);
        var csv = app.api.get("/v1/sheets/day/" + Counter.DAY + "/csv");
        assertThat(csv.text()).isEqualTo("rank,titleId,title,author,loans\r\n1,hw-0006,\"Soup, Mostly\",Hattie Quillfeather,12\r\n"
                + "2,hw-0112,The Salt Orchard,Ines Marlowe,9\r\n3,qa-1-a,,,1\r\n");
        assertThat(csv.headers().firstValue("Content-Disposition")).contains("attachment; filename=\"dueslip-day-2026-12-29-open.csv\"");
    }

    /** Ported from the lesson (ServeStaleTest): counting is down for a day, and the figures stay, with their time. */
    @Test
    void oldFiguresAreServedAndSayHowOldTheyAre() {
        given(examples());
        clock.advance(Duration.ofSeconds(9));
        assertThat(app.api.board("last-60-minutes").body().required("state").asString()).isEqualTo("catching-up");
        clock.advance(Duration.ofDays(1));
        var board = app.api.board("last-60-minutes").body();
        assertThat(board.required("state").asString()).isEqualTo("stopped");
        assertThat(board.required("countedUpTo")).isEqualTo(json("board").required("countedUpTo"));
        assertThat(board.required("titles")).isEqualTo(json("board").required("titles"));
        assertThat(board.required("facts").toString()).contains("Computed once for everyone, 1,440 min ago");
        for (var path : List.of("/v1/sheets", "/v1/sheets/day/" + Counter.DAY, "/v1/titles/hw-0112", "/api/counting")) {
            assertThat(app.api.get(path).body().required("state").asString()).as(path).isEqualTo("stopped");
        }
        assertThat(app.ready()).isTrue();
    }

    /** Programs compare them as text. */
    @Test
    void timesHaveThreeDigits() {
        var records = examples();
        records.set(2, counter.record("board:today", REVISION,
                Counter.at(Counter.board("today", REVISION), Instant.parse("2026-12-30T14:07:42Z"), Instant.parse("2026-12-30T14:07:41.5Z"))));
        given(records);
        clock.advance(Duration.ofNanos(500_999_999));                                       // to 14:07:43.000999999
        var board = app.api.board("today").body();
        assertThat(board.required("computedAt").asString()).isEqualTo("2026-12-30T14:07:42.000Z");
        assertThat(board.required("countedUpTo").asString()).isEqualTo("2026-12-30T14:07:41.500Z");
        assertThat(board.required("serverTime").asString()).as("cut, not rounded").isEqualTo("2026-12-30T14:07:43.000Z");
    }
}
