package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.windows.LastHour;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** The texts of contracts/README.md, "Facts", in the network's time. One with nothing to tell is empty. */
final class Facts {

    private static final Duration LONG_HELD = Duration.ofSeconds(5);

    private final DateTimeFormatter minute;
    private final DateTimeFormatter second;

    Facts(ZoneId zone) {
        this.minute = DateTimeFormatter.ofPattern("HH:mm").withZone(zone);
        this.second = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(zone);
    }

    Optional<Fact> merged(Merged list) {
        int first = Math.min(10, list.titles().size());
        return fact(first > 0, "merged", "Merged from " + number(list.firstTen().size(), "shard") + ": "
                + list.firstTen().stream().map(String::valueOf).collect(Collectors.joining(" + ")) + " of the first "
                + (first == 1 ? "title" : first + " titles"));
    }

    Optional<Fact> rows(Tally sinceTheLast) {
        return fact(sinceTheLast.loans() > 0, "rows", number(sinceTheLast.loans(), "loan") + " since the last publication became "
                + number(sinceTheLast.rowUpdates(), "row update"));
    }

    Optional<Fact> windowMoved(LastHour window) {
        var at = minute.format(window.minute());
        return fact(true, "window-moved", "The window moved at " + at + ": " + minute.format(window.start().minus(Duration.ofMinutes(1)))
                + " left, " + at + " came in");
    }

    Optional<Fact> repeats(long lastMinute) {
        return fact(lastMinute > 0, "repeats", number(lastMinute, "request") + " in the last minute "
                + (lastMinute == 1 ? "was a repeat" : "were repeats") + " and not counted again");
    }

    Optional<Fact> held(List<CountingFigures.Partition> partitions, Instant countedUpTo, Instant now) {
        var holding = partitions.stream().filter(partition -> partition.held() && partition.countedUpTo().equals(countedUpTo)).findFirst();
        return holding.filter(partition -> Duration.between(countedUpTo, now).compareTo(LONG_HELD) > 0)
                .map(partition -> new Fact("held", "Counted up to " + second.format(countedUpTo) + " because a transaction on partition "
                        + partition.partition() + " is still open"));
    }

    @SafeVarargs
    static List<Fact> of(Optional<Fact>... facts) {
        return Stream.of(facts).flatMap(Optional::stream).toList();
    }

    private static Optional<Fact> fact(boolean told, String key, String text) {
        return told ? Optional.of(new Fact(key, text)) : Optional.empty();
    }

    private static String number(long number, String what) {
        return String.format(Locale.UK, "%,d %s%s", number, what, number == 1 ? "" : "s");
    }
}
