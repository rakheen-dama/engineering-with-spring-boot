package com.engineeringwithspringboot.showcase.topk.loancounter.windows;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.topk.loancounter.support.Vectors;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** contracts/vectors/windows.json: when hours, days and months begin and end, and in which zones that can be said. */
class NetworkTimeTest {

    static List<Arguments> cases() {
        return Vectors.cases("windows", "cases");
    }

    static List<Arguments> loans() {
        return Vectors.cases("windows", "loans");
    }

    static List<Arguments> sheets() {
        return Vectors.cases("windows", "sheets");
    }

    static List<Arguments> zones() {
        return Vectors.cases("windows", "zones");
    }

    private static NetworkTime time(JsonNode one) {
        return new NetworkTime(ZoneId.of(one.required("zone").asString()));
    }

    private static Instant instant(JsonNode text) {
        return Instant.parse(text.asString());
    }

    @ParameterizedTest
    @MethodSource("cases")
    void whatIsUnderWay(JsonNode one) {
        var time = time(one);
        var now = instant(one.required("now"));
        var hour = new LastHour(time.start(Kind.MINUTE, now));
        assertThat(List.of(hour.start(), hour.end())).isEqualTo(span(one.required("last-60-minutes")));
        assertThat(List.of(time.start(Kind.DAY, now), time.end(Kind.DAY, now))).isEqualTo(span(one.required("today")));
        assertThat(List.of(time.start(Kind.MONTH, now), time.end(Kind.MONTH, now))).isEqualTo(span(one.required("this-month")));
    }

    private static List<Instant> span(JsonNode bounds) {
        return List.of(instant(bounds.get(0)), instant(bounds.get(1)));
    }

    @ParameterizedTest
    @MethodSource("loans")
    void whereALoanBelongs(JsonNode one) {
        var time = time(one);
        var at = instant(one.required("loanedAt"));
        assertThat(time.start(Kind.MINUTE, at)).isEqualTo(instant(one.required("minute")));
        assertThat(time.start(Kind.HOUR, at).toString()).startsWith(one.required("hour").asString().replace("Z", ":00"));
        assertThat(time.date(time.start(Kind.DAY, at))).isEqualTo(LocalDate.parse(one.required("day").asString()));
        assertThat(YearMonth.from(time.date(time.start(Kind.MONTH, at)))).isEqualTo(YearMonth.parse(one.required("month").asString()));
    }

    @ParameterizedTest
    @MethodSource("sheets")
    void boundsOfWhatIsOver(JsonNode one) {
        var time = time(one);
        var kind = Kind.valueOf(one.required("kind").asString().toUpperCase(java.util.Locale.ROOT));
        var start = instant(one.required("start"));
        var end = instant(one.required("end"));
        assertThat(time.start(kind, start)).isEqualTo(start);
        assertThat(time.end(kind, start)).isEqualTo(end);
        assertThat(time.start(kind, end.minusMillis(1))).isEqualTo(start);
        assertThat(time.start(kind, end)).isEqualTo(end);
    }

    @ParameterizedTest
    @MethodSource("zones")
    void wholeHoursFromUtcOnly(JsonNode one) {
        if (one.required("taken").asBoolean()) {
            assertThat(time(one).zone().getId()).isEqualTo(one.required("zone").asString());
        } else {
            assertThatThrownBy(() -> time(one)).isInstanceOf(DateTimeException.class).hasMessageContaining(one.required("zone").asString());
        }
    }
}
