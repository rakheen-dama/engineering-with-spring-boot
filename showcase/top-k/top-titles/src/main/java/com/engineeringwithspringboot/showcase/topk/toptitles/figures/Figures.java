package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import com.engineeringwithspringboot.showcase.topk.toptitles.catalogue.Catalogue;
import com.engineeringwithspringboot.showcase.topk.toptitles.figures.TitleAnswer.InWindow;
import com.engineeringwithspringboot.showcase.topk.toptitles.figures.TitleAnswer.OnDay;
import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Fact;
import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Kind;
import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Snapshot;
import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Snapshot.Listed;
import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.SnapshotJson;
import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Snapshots;
import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Window;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Deadline;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Refused;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Refused.Code;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/** The answers. Nothing is worked out here but how old the figures are: loan-counter did the rest, once for everybody. */
@Service
class Figures {

    private static final String LIST = "sheets";
    private static final int DAYS_ON_A_TITLES_PAGE = 7;
    private static final Duration FOR_SMALL_ANSWERS = Duration.ofSeconds(1);

    private final Snapshots snapshots;
    private final SnapshotJson json;
    private final Catalogue catalogue;
    private final InstantSource clock;
    private final Places lists = new Places(8);
    private final Places titlePages = new Places(4);                 // eleven lists each, and never in the board's way

    Figures(Snapshots snapshots, SnapshotJson json, Catalogue catalogue, InstantSource clock) {
        this.snapshots = snapshots;
        this.json = json;
        this.catalogue = catalogue;
        this.clock = clock;
    }

    BoardAnswer board(Window window, int limit) {
        return lists.take(deadline -> board(window, limit, deadline));
    }

    SheetAnswer sheet(Kind kind, String id, int limit) {
        return lists.take(deadline -> sheet(kind, id, limit, deadline));
    }

    TitleAnswer title(String titleId) {
        return titlePages.take(deadline -> title(titleId, deadline));
    }

    private BoardAnswer board(Window window, int limit, Deadline deadline) {
        var board = read(snapshots.read(deadline, key(window)).getFirst(), Snapshot.Board.class);
        var now = now();
        var facts = Stream.concat(board.facts().stream(), Stream.of(new Fact("computed-once", "Computed once for everyone, "
                + age(board.computedAt(), now) + " ago; this answer was one Redis read"))).toList();
        return new BoardAnswer(board.window(), board.zone(), board.start(), board.end(), board.revision(), board.computedAt(), board.countedUpTo(),
                board.loans(), board.incomplete(), board.waiting(), rows(board.titles(), limit), facts, now,
                State.at(now, board.computedAt(), board.countedUpTo()));
    }

    SheetsAnswer sheets() {
        var list = read(snapshots.read(Deadline.in(FOR_SMALL_ANSWERS), LIST).getFirst(), Snapshot.Sheets.class);
        var now = now();
        return new SheetsAnswer(list.zone(), list.revision(), list.computedAt(), list.countedUpTo(), list.sheets(), now,
                State.at(now, list.computedAt(), list.countedUpTo()));
    }

    /** The list is newer than the sheet. If it names the very revision at hand, nothing has changed since, and its times hold here too. */
    private SheetAnswer sheet(Kind kind, String id, int limit, Deadline deadline) {
        var found = snapshots.read(deadline, LIST, key(kind, id));
        var list = read(found.get(0), Snapshot.Sheets.class);
        var head = list.sheets().stream().filter(sheet -> sheet.kind() == kind && sheet.id().equals(id)).findFirst()
                .orElseThrow(() -> new Refused(Code.NOT_FOUND));
        var sheet = read(found.get(1), Snapshot.Sheet.class);
        var times = head.revision() == sheet.revision() ? list : sheet;
        var now = now();
        return new SheetAnswer(sheet.kind(), sheet.id(), sheet.start(), sheet.end(), sheet.openUntil(), sheet.openUntilDay(), sheet.status(),
                sheet.loans(), sheet.cameInLater(), sheet.zone(), sheet.revision(), times.computedAt(), times.countedUpTo(),
                rows(sheet.titles(), limit), now, State.at(now, list.computedAt(), list.countedUpTo()));
    }

    private TitleAnswer title(String titleId, Deadline deadline) {
        var found = snapshots.read(deadline, Stream.concat(Arrays.stream(Window.values()).map(Figures::key), Stream.of(LIST)).toArray(String[]::new));
        var list = read(found.getLast(), Snapshot.Sheets.class);
        var windows = new ArrayList<InWindow>();
        var countedUpTo = Instant.MAX;
        for (var text : found.subList(0, Window.values().length)) {
            var board = read(text, Snapshot.Board.class);
            var place = Place.of(titleId, board.titles());
            windows.add(new InWindow(board.window(), board.start(), board.end(), place.rank(), place.loans()));
            countedUpTo = board.countedUpTo().isBefore(countedUpTo) ? board.countedUpTo() : countedUpTo;
        }
        var book = catalogue.find(titleId);
        var days = days(titleId, list, deadline);
        var now = now();
        return new TitleAnswer(titleId, book.title(), book.author(), list.zone(), countedUpTo, now,
                State.at(now, list.computedAt(), list.countedUpTo()), windows, days);
    }

    private List<OnDay> days(String titleId, Snapshot.Sheets list, Deadline deadline) {
        var keys = list.sheets().stream().filter(sheet -> sheet.kind() == Kind.DAY).limit(DAYS_ON_A_TITLES_PAGE)
                .map(sheet -> key(Kind.DAY, sheet.id())).toArray(String[]::new);
        if (keys.length == 0) {
            return List.of();
        }
        return snapshots.read(deadline, keys).stream().map(text -> {
            var sheet = read(text, Snapshot.Sheet.class);
            var place = Place.of(titleId, sheet.titles());
            return new OnDay(sheet.id(), sheet.status(), place.rank(), place.loans());
        }).toList();
    }

    CountingAnswer counting() {
        var counting = read(snapshots.read(Deadline.in(FOR_SMALL_ANSWERS), "counting").getFirst(), Snapshot.Counting.class);
        var now = now();
        return new CountingAnswer(counting.zone(), counting.revision(), counting.computedAt(), counting.countedUpTo(), counting.partitions(),
                counting.repeats(), counting.setAside(), counting.gaps(), now, State.at(now, counting.computedAt(), counting.countedUpTo()));
    }

    /** What isn't there is never answered with an empty list: nobody could tell it from a day without loans. */
    private <T extends Snapshot> T read(String text, Class<T> type) {
        if (text == null) {
            throw new Refused(Code.FIGURES_UNAVAILABLE);
        }
        return json.read(text, type);
    }

    private List<Row> rows(List<Listed> titles, int limit) {
        return IntStream.range(0, Math.min(limit, titles.size())).mapToObj(i -> {
            var listed = titles.get(i);
            var book = catalogue.find(listed.titleId());
            return new Row(i + 1, listed.titleId(), book.title(), book.author(), listed.loans());
        }).toList();
    }

    /** After Redis has answered, so that no figure is newer than this. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    /** {@code 0.4 s}, cut and not rounded; from a minute on {@code 12 min}. */
    private static String age(Instant computedAt, Instant now) {
        long millis = Math.max(0, Duration.between(computedAt, now).toMillis());
        return millis < 60_000 ? "%d.%d s".formatted(millis / 1_000, millis % 1_000 / 100) : String.format(Locale.ROOT, "%,d min", millis / 60_000);
    }

    private static String key(Window window) {
        return "board:" + window.key();
    }

    private static String key(Kind kind, String id) {
        return "sheet:" + kind.key() + ":" + id;
    }
}
