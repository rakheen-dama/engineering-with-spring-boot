package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Additions.Sum;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Missing;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Position;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.LastHour;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

/** One revision: what all shards said, made into the records that go out. */
final class Publication {

    private final long revision;
    private final Instant computedAt;
    private final NetworkTime time;
    private final Sheets sheets;
    private final int keep;
    private final List<ShardReader.Boards> shards;
    private final Instant countedUpTo;
    private final List<Missing> missing;
    private final List<CountingFigures.Partition> partitions;

    Publication(long revision, Instant computedAt, NetworkTime time, Sheets sheets, int keep, List<ShardReader.Boards> shards, Ends ends,
                History history) {
        this.revision = revision;
        this.computedAt = computedAt;
        this.time = time;
        this.sheets = sheets;
        this.keep = keep;
        this.shards = shards;
        var progress = shards.stream().map(ShardReader.Boards::progress).toList();
        this.countedUpTo = Progress.countedUpTo(progress);
        this.missing = Progress.missing(progress);
        this.partitions = IntStream.range(0, shards.size()).boxed().flatMap(shard -> {
            var rate = history.rate(shard, computedAt, shards.get(shard).tally());
            return shards.get(shard).progress().positions().stream().map(position -> partition(shard, position, ends, rate));
        }).sorted(Comparator.comparingInt(CountingFigures.Partition::partition)).toList();
    }

    private static CountingFigures.Partition partition(int shard, Position position, Ends ends, History.Rate rate) {
        return new CountingFigures.Partition(position.partition(), shard, position.nextOffset(), ends.all().get(position.partition()),
                ends.waiting(position), position.countedUpTo(), rate.loans(), rate.rows(), ends.held(position));
    }

    private List<Tally> tallies() {
        return shards.stream().map(ShardReader.Boards::tally).toList();
    }

    Board board(Window window, Facts facts, History history) {
        var parts = shards.stream().map(shard -> shard.windows().get(window)).toList();
        var list = Merged.of(parts.stream().map(ShardReader.Part::titles).toList(), keep);
        var start = window.start(time, computedAt);
        var end = window.end(time, computedAt);
        boolean incomplete = missing.stream().anyMatch(some -> window == Window.EVER || some.touches(start, end));
        return new Board(window, time.zone().getId(), start, end, revision, computedAt, countedUpTo,
                parts.stream().mapToLong(ShardReader.Part::loans).sum(), incomplete,
                partitions.stream().mapToLong(CountingFigures.Partition::waiting).sum(), list.titles(), Facts.of(
                        facts.merged(list),
                        facts.rows(history.sinceTheLast(tallies())),
                        window == Window.LAST_60_MINUTES ? facts.windowMoved(new LastHour(time.start(Kind.MINUTE, computedAt)))
                                : Optional.empty(),
                        facts.repeats(history.repeatsInTheLastMinute(computedAt, tallies())),
                        facts.held(partitions, countedUpTo, computedAt)));
    }

    CountingFigures counting(History history) {
        return new CountingFigures(time.zone().getId(), revision, computedAt, countedUpTo, partitions,
                new CountingFigures.Repeats(tallies().stream().mapToLong(Tally::repeats).sum(),
                        history.repeatsInTheLastMinute(computedAt, tallies())),
                Notes.of(shards.stream().map(ShardReader.Boards::setAside).toList()),
                Notes.of(shards.stream().map(ShardReader.Boards::gaps).toList()));
    }

    /** As the boards' reading found it: what is compared with the sheet as it was last sent. */
    boolean isUpToDate(SheetSpan span, Published last) {
        return last != null && last.holds(sum(shards.stream().map(shard -> shard.sheets().get(span)).toList()),
                sheets.status(span, countedUpTo, missing), computedAt);
    }

    /** A sheet with what its own reading found, marks included. */
    Sheet sheet(SheetSpan span, List<ShardReader.SheetParts> parts) {
        var progress = parts.stream().map(ShardReader.SheetParts::progress).toList();
        var upTo = Progress.countedUpTo(progress);
        var sum = sum(parts.stream().map(part -> part.sums().get(span)).toList());
        return new Sheet(span.kind().text(), span.id(), span.start(), span.end(), sheets.openUntil(span), sheets.openUntilDay(span),
                sheets.status(span, upTo, Progress.missing(progress)), sum.loans(), sum.cameInLater(), revision, time.zone().getId(),
                computedAt, upTo, Merged.of(parts.stream().map(part -> part.titles().get(span)).toList(), keep).titles());
    }

    private static Sum sum(Collection<Sum> shards) {
        return shards.stream().reduce(new Sum(0, 0), Sum::plus);
    }

    Published asPublished(Sheet sheet, SheetSpan span) {
        return new Published(span.key(), revision, sheet.loans(), sheet.cameInLater(), sheet.status(), computedAt);
    }

    /** @param last what each sheet's newest record says, those of this publication included */
    SheetList list(List<SheetSpan> listed, Map<String, Published> last) {
        var entries = new ArrayList<SheetList.Entry>();
        for (var span : listed) {
            var sheet = last.get(span.key());
            entries.add(new SheetList.Entry(span.kind().text(), span.id(), span.start(), span.end(), sheets.openUntil(span),
                    sheets.openUntilDay(span), sheet.status(), sheet.loans(), sheet.cameInLater(), sheet.revision()));
        }
        return new SheetList(time.zone().getId(), revision, computedAt, countedUpTo, entries);
    }
}
