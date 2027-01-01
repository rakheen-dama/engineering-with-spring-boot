package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.CannotCount;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shards;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Books;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Databases;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Postgres;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Settings;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.TestClock;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** contracts/counting.md, "Opening figures". */
class OpeningFiguresTest {

    private static final TestClock CLOCK = new TestClock("2026-12-30T14:07:42.500Z");
    private static final Path LOCAL = Path.of("../contracts/data/opening.csv");

    @TempDir
    Path folder;

    private static OpeningFigures figures(Object file) {
        var p = Settings.of(List.of("jdbc:none")).properties();
        return new OpeningFigures(new CounterProperties(p.database(), p.topics(), p.timeZone(), file.toString(), p.sumFor(), p.publishEvery(),
                p.keep(), p.oldest(), p.clockAllowance(), p.keepKeys(), p.keepMinutes(), p.keepHours()), CLOCK);
    }

    private Path file(String text) throws Exception {
        return Files.writeString(folder.resolve("opening.csv"), text);
    }

    private static Map<String, Long> ever(Shards shards) {
        var ever = new TreeMap<String, Long>();
        shards.all().forEach(shard -> new Books(shard).ever().forEach((title, loans) ->
                assertThat(ever.put(title, loans)).as(title + " on two shards").isNull()));
        return ever;
    }

    /** Compose's own file: every title once, on its shard, in <i>ever</i> and nowhere else. */
    @Test
    void theLocalFile() throws Exception {
        var expected = new TreeMap<String, Long>();
        Files.readAllLines(LOCAL).stream().skip(1).map(line -> line.split(",")).forEach(line -> expected.put(line[0], Long.valueOf(line[1])));
        var shards = Databases.open(Settings.of(Postgres.newShards(4)), CLOCK, figures(LOCAL));
        try {
            assertThat(ever(shards)).isEqualTo(expected).hasSize(600);
            long total = 0;
            for (var shard : shards.all()) {
                var books = new Books(shard);
                assertThat(books.ever().keySet()).allMatch(shard::holds);
                assertThat(books.totals(Kind.EVER)).containsExactly("1970-01-01T00:00:00Z " + books.ever().values().stream().mapToLong(Long::longValue).sum() + " 0");
                total += books.number("SELECT sum(loans) FROM window_totals");
                assertThat(books.number("SELECT (SELECT count(*) FROM loans_by_month) + (SELECT count(*) FROM loans_by_day) + (SELECT loans FROM tallies)")).isZero();
                assertThat(books.rows("SELECT name, imported_at = '2026-12-30T14:07:42.500Z' FROM imports")).containsExactly("(opening,t)");
            }
            assertThat(total).isEqualTo(278_673);
        } finally {
            shards.destroy();
        }
    }

    /** Once taken, the file is never read again: another one, or none, changes nothing. */
    @Test
    void once() throws Exception {
        var settings = Settings.of(Postgres.newShards(2));
        var file = file("titleId,loans\na,5\nb,7\n");
        Databases.open(settings, CLOCK, figures(file)).destroy();
        file("this makes no sense");
        for (var later : List.of(file.toString(), folder.resolve("gone.csv").toString(), "")) {
            var shards = Databases.open(settings, CLOCK, figures(later));
            assertThat(ever(shards)).isEqualTo(Map.of("a", 5L, "b", 7L));
            shards.destroy();
        }
    }

    @Test
    void twoInstancesStartAtOnce() throws Exception {
        var settings = Settings.of(Postgres.newShards(1));
        Databases.open(settings, CLOCK).destroy();
        var file = file("titleId,loans\na,5\nb,7\n");
        var go = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var starts = new ArrayList<Future<?>>();
            for (int i = 0; i < 6; i++) {
                var shards = Databases.open(settings, CLOCK);
                starts.add(threads.submit(() -> {
                    try {
                        go.await(20, TimeUnit.SECONDS);
                        figures(file).prepare(shards.of(0));
                    } finally {
                        shards.destroy();
                    }
                    return null;
                }));
            }
            go.countDown();
            for (var start : starts) {
                start.get(30, TimeUnit.SECONDS);
            }
        } finally {
            go.countDown();
        }
        var shards = Databases.open(settings, CLOCK);
        assertThat(ever(shards)).isEqualTo(Map.of("a", 5L, "b", 7L));
        assertThat(new Books(shards.of(0)).totals(Kind.EVER)).containsExactly("1970-01-01T00:00:00Z 12 0");
        shards.destroy();
    }

    /** It says which line, and nothing of the file has been taken. */
    @ParameterizedTest
    @CsvSource({"'', first line", "'titleId;loans|a;5', first line", "'a,5', first line", "'titleId,loans', no titles", "'titleId,loans|a,5|b,0', line 3",
            "'titleId,loans|a,5|b,-1', line 3", "'titleId,loans|a,5|b,1.5', line 3", "'titleId,loans|a,5|b', line 3", "'titleId,loans|a,5||b,7', line 3",
            "'titleId,loans|a,5|/b,7', line 3", "'titleId,loans|a,5|b,9999999999999', line 3", "'titleId,loans|a,5|b,7|a,5', line 4"})
    void aFileThatMakesNoSense(String text, String why) throws Exception {
        var settings = Settings.of(Postgres.newShards(1));
        var file = file(text.replace('|', '\n'));
        assertThatThrownBy(() -> Databases.open(settings, CLOCK, figures(file))).isInstanceOf(CannotCount.class)
                .hasMessageContainingAll("OPENING_FIGURES", file.toString(), why);
        var shards = Databases.open(settings, CLOCK);
        assertThat(ever(shards)).isEmpty();
        assertThat(new Books(shards.of(0)).number("SELECT count(*) FROM imports")).isZero();
        shards.destroy();
    }

    @Test
    void aFileThatIsNotThere() {
        assertThatThrownBy(() -> Databases.open(Settings.of(Postgres.newShards(1)), CLOCK, figures(folder.resolve("none.csv"))))
                .isInstanceOf(CannotCount.class).hasMessageContaining("no such file");
    }

    /** What Docker makes of a mount whose file isn't there, and a file with other rights. */
    @Test
    void whatCannotBeRead() throws Exception {
        var locked = file("titleId,loans\na,5\n");
        Files.setPosixFilePermissions(locked, Set.of());
        for (var path : List.of(folder, locked)) {
            assertThatThrownBy(() -> Databases.open(Settings.of(Postgres.newShards(1)), CLOCK, figures(path))).isInstanceOf(CannotCount.class)
                    .hasMessageContainingAll("OPENING_FIGURES", path.toString(), path.equals(folder) ? "it is a folder" : "it can't be read");
        }
    }

    /** With Windows' line ends, and without a last one. */
    @Test
    void otherLineEnds() throws Exception {
        var shards = Databases.open(Settings.of(Postgres.newShards(1)), CLOCK, figures(file("titleId,loans\r\na,5\r\nb,7")));
        assertThat(ever(shards)).isEqualTo(Map.of("a", 5L, "b", 7L));
        shards.destroy();
    }
}
