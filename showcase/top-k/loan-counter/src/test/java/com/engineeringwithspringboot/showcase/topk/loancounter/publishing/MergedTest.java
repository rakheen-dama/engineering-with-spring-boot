package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shards;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Databases;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Postgres;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Settings;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.TestClock;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Vectors;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** Gap 17: ties are cut in one order, on the shards and in the merge. */
class MergedTest {

    private static final TestClock CLOCK = new TestClock("2026-12-30T14:07:42.500Z");
    private static Shards shards;

    @BeforeAll
    static void open() {
        shards = Databases.fresh(4, CLOCK);
    }

    @AfterAll
    static void close() {
        shards.destroy();
    }

    static List<Arguments> cases() {
        return Vectors.cases("merge", "cases");
    }

    private static List<Title> titles(JsonNode list) {
        var titles = new ArrayList<Title>();
        list.forEach(pair -> titles.add(new Title(pair.get(0).asString(), pair.get(1).asLong())));
        return titles;
    }

    private static List<Integer> numbers(JsonNode list) {
        var numbers = new ArrayList<Integer>();
        list.forEach(number -> numbers.add(number.asInt()));
        return numbers;
    }

    @ParameterizedTest
    @MethodSource("cases")
    void oneList(JsonNode one) {
        var lists = new ArrayList<List<Title>>();
        one.required("shards").forEach(shard -> lists.add(titles(shard)));
        var merged = Merged.of(lists, one.required("keep").asInt());
        assertThat(merged.titles()).isEqualTo(titles(one.required("merged")));
        assertThat(merged.firstTen()).isEqualTo(numbers(one.required("firstTenByShard")));
    }

    /** The same with the shards' own queries, for every table that is listed. */
    @ParameterizedTest
    @MethodSource("cases")
    void readFromTheShards(JsonNode one) {
        var lists = new ArrayList<List<Title>>();
        one.required("shards").forEach(shard -> lists.add(titles(shard)));
        eachTableGives(one, lists);
    }

    /** All titles on one shard, which then has to cut the list itself: the same titles stay. */
    @ParameterizedTest
    @MethodSource("cases")
    void cutOnTheShard(JsonNode one) {
        var all = new ArrayList<Title>();
        one.required("shards").forEach(shard -> all.addAll(titles(shard)));
        eachTableGives(one, List.of(List.of(), List.of(), all, List.of()));
    }

    private static void eachTableGives(JsonNode one, List<List<Title>> onShards) {
        int keep = one.required("keep").asInt();
        var properties = Instance.keep(Settings.of(Postgres.newShards(1)).properties(), keep);
        var time = new NetworkTime(ZoneId.of("Europe/London"));
        var reader = new ShardReader(time, properties);
        var yesterday = new Sheets(time, properties).listed(CLOCK.instant()).stream().filter(sheet -> sheet.id().equals("2026-12-29")).toList();
        var lists = new ArrayList<ShardReader.Boards>();
        var days = new ArrayList<List<Title>>();
        for (int shard = 0; shard < 4; shard++) {
            var db = shards.of(shard).db();
            db.sql("TRUNCATE loans_ever, loans_last_hour, loans_by_day, loans_by_month").update();
            for (var title : onShards.get(shard)) {
                db.sql("INSERT INTO loans_ever VALUES (?, ?)").params(title.titleId(), title.loans()).update();
                db.sql("INSERT INTO loans_last_hour VALUES (?, ?)").params(title.titleId(), title.loans()).update();
                db.sql("INSERT INTO loans_by_month VALUES ('2026-12-01T00:00:00Z', ?, ?)").params(title.titleId(), title.loans()).update();
                db.sql("INSERT INTO loans_by_day VALUES ('2026-12-30T00:00:00Z', ?1, ?2), ('2026-12-29T00:00:00Z', ?1, ?2)"
                        .replace("?1", "'" + title.titleId() + "'").replace("?2", "" + title.loans())).update();
            }
            lists.add(reader.boards(shards.of(shard), CLOCK.instant(), List.of()).orElseThrow());
            days.add(reader.sheets(shards.of(shard), yesterday).titles().get(yesterday.getFirst()));
        }
        for (var window : Window.values()) {
            assertThat(Merged.of(lists.stream().map(boards -> boards.windows().get(window).titles()).toList(), keep).titles()).as(window.text())
                    .isEqualTo(titles(one.required("merged")));
        }
        assertThat(Merged.of(days, keep).titles()).isEqualTo(titles(one.required("merged")));
    }

    /** The lesson's episode 8: the first ten are ten index entries, however many titles there are, also in an hour that is new. */
    @Test
    void theFirstTenAreTenRows() {
        var some = Databases.fresh(1, CLOCK);
        try {
            var db = some.of(0).db();
            for (var kind : List.of(Kind.HOUR, Kind.DAY, Kind.MONTH)) {
                db.sql("INSERT INTO " + kind.table() + " (" + kind.text() + """
                        , title_id, loans) SELECT at, 't' || t, t % 50 + 1 FROM generate_series(1, 20000) t,
                            unnest('{2026-11-01T00:00:00Z,2026-12-01T00:00:00Z}'::timestamptz[]) at""").update();
                db.sql("ANALYZE " + kind.table()).update();
                db.sql("INSERT INTO " + kind.table() + " (" + kind.text() + """
                        , title_id, loans) SELECT '2026-12-30T00:00:00Z', 't' || t, t % 50 + 1 FROM generate_series(1, 20000) t""").update();
                for (var start : List.of("2026-12-01T00:00:00Z", "2026-12-30T00:00:00Z")) {
                    var plan = String.join("\n", db.sql("EXPLAIN (ANALYZE, BUFFERS OFF, TIMING OFF) " + ShardReader.top(kind))
                            .params(OffsetDateTime.parse(start), 10).query(String.class).list());
                    assertThat(plan).as(kind + " " + start).contains("_top").doesNotContain("Sort").doesNotContainPattern("rows=[0-9]{3,}[.0-9]* loops");
                }
            }
        } finally {
            some.destroy();
        }
    }
}
