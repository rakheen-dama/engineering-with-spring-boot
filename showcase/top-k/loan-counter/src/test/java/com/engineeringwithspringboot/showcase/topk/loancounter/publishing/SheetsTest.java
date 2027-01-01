package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Additions.Sum;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Missing;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Settings;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Vectors;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** contracts/windows.md, "The board" and "The sheets", and counting.md, "Status": the vectors. */
class SheetsTest {

    static List<Arguments> cases() {
        return Vectors.cases("windows", "cases");
    }

    static List<Arguments> sheets() {
        return Vectors.cases("windows", "sheets");
    }

    static List<Arguments> statuses() {
        return Vectors.cases("counting", "statuses");
    }

    static List<Arguments> resend() {
        return Vectors.cases("counting", "resend");
    }

    private static NetworkTime time(JsonNode one) {
        return new NetworkTime(ZoneId.of(one.path("zone").asString("Europe/London")));
    }

    private static Sheets sheets(JsonNode one) {
        return new Sheets(time(one), Settings.of(List.of("jdbc:none")).properties());
    }

    private static Instant instant(JsonNode one, String field) {
        return Instant.parse(one.required(field).asString());
    }

    @ParameterizedTest
    @MethodSource("cases")
    void whatIsThere(JsonNode one) {
        var now = instant(one, "now");
        var expected = new ArrayList<String>();
        for (var kind : List.of("hour", "day", "month")) {
            one.required(kind + "s").forEach(id -> expected.add("sheet:" + kind + ":" + id.asString()));
        }
        assertThat(sheets(one).listed(now)).extracting(SheetSpan::key).isEqualTo(expected);
        for (var window : List.of(Window.LAST_60_MINUTES, Window.TODAY, Window.THIS_MONTH)) {
            assertThat(window.start(time(one), now)).isEqualTo(Instant.parse(one.required(window.text()).get(0).asString()));
            assertThat(window.end(time(one), now)).isEqualTo(Instant.parse(one.required(window.text()).get(1).asString()));
        }
    }

    @ParameterizedTest
    @MethodSource("sheets")
    void untilWhenLoansComeIn(JsonNode one) {
        var sheets = sheets(one);
        var sheet = sheets.listed(instant(one, "end")).stream().filter(some -> some.kind() == Kind.valueOf(
                one.required("kind").asString().toUpperCase(Locale.ROOT))).findFirst().orElseThrow();
        assertThat(sheet).isEqualTo(new SheetSpan(sheet.kind(), one.required("id").asString(), instant(one, "start"), instant(one, "end")));
        assertThat(sheets.openUntil(sheet)).isEqualTo(instant(one, "openUntil"));
        assertThat(sheets.openUntilDay(sheet)).hasToString(one.required("openUntilDay").asString());
        assertThat(sheets.status(sheet, instant(one, "finalFrom").minusMillis(1), List.of())).isEqualTo(Status.OPEN);
        assertThat(sheets.status(sheet, instant(one, "finalFrom"), List.of())).isEqualTo(Status.FINAL);
    }

    @ParameterizedTest
    @MethodSource("statuses")
    void openFinalOrIncomplete(JsonNode one) {
        var missing = new ArrayList<Missing>();
        one.required("missing").forEach(span -> missing.add(new Missing(seconds(span.get(0)), seconds(span.get(1)))));
        var sheet = new SheetSpan(Kind.DAY, "a-day", seconds(one.required("start")), seconds(one.required("end")));
        assertThat(sheets(one).status(sheet, seconds(one.required("countedUpTo")), missing).text()).isEqualTo(one.required("status").asString());
    }

    private static Instant seconds(JsonNode number) {
        return Instant.ofEpochSecond(number.asLong());
    }

    @ParameterizedTest
    @MethodSource("resend")
    void whenASheetGoesOut(JsonNode one) {
        var at = Instant.parse("2026-12-30T14:07:42.500Z");
        var then = one.required("published");
        var last = then.isNull() ? null : new Published("sheet:day:a-day", 1, then.required("loans").asLong(), then.required("cameInLater").asLong(),
                status(then), at.minusSeconds(then.required("sentSecondsAgo").asLong()));
        var now = one.required("now");
        boolean holds = last != null && last.holds(new Sum(now.required("loans").asLong(), now.required("cameInLater").asLong()), status(now), at);
        assertThat(!holds).isEqualTo(one.required("send").asBoolean());
    }

    private static Status status(JsonNode one) {
        return Status.valueOf(one.required("status").asString().toUpperCase(Locale.ROOT));
    }
}
