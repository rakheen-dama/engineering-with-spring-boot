package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import static com.engineeringwithspringboot.showcase.topk.loancounter.publishing.Counting.loans;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Loan;
import com.engineeringwithspringboot.showcase.topk.loancounter.reading.LoansTopic.KafkaAway;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Books;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Kafka;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Postgres;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Settings;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.TestClock;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** contracts/counting.md, "Publishing" and "Status"; events.md, "top-titles.snapshots" and "The operator's figures". */
class PublisherTest {

    private static final AtomicInteger MADE = new AtomicInteger();
    private static final NetworkTime TIME = new NetworkTime(ZoneId.of("Europe/London"));
    private static final String NOW = "2026-12-30T14:07:42.500Z";
    private static final String MARK = "2026-12-30T14:07:40.000Z";

    private final TestClock clock = new TestClock(NOW);
    private final List<Instance> instances = new ArrayList<>();
    private Settings settings;
    private String snapshots;
    private Instance one;
    private Counting counting;

    @BeforeEach
    void fourShardsAndTheTopics() {
        settings = Settings.of(Postgres.newShards(4)).loans("publishing-" + MADE.incrementAndGet());
        snapshots = settings.properties().topics().snapshots();
        Kafka.shared().declare(settings.loans(), 4, Map.of());
        Kafka.shared().declare(snapshots, 1, Map.of("cleanup.policy", "compact"));
        one = instance(settings.properties().keep(), null);
        counting = new Counting(one.shards, TIME, clock);
    }

    @AfterEach
    void close() {
        instances.forEach(Instance::close);
    }

    private Instance instance(int keep, ShardReader reader) {
        var instance = new Instance(settings, clock, keep, Kafka.shared().address(), reader);
        instances.add(instance);
        return instance;
    }

    private Sent sent(String key) {
        return Sent.newest(snapshots).get(key);
    }

    private static List<String> top(List<Loan> loans, Predicate<Instant> lentThen, int keep) {
        var counts = new TreeMap<String, Long>();
        loans.stream().filter(loan -> lentThen.test(loan.loanedAt())).forEach(loan -> counts.merge(loan.titleId(), 1L, Long::sum));
        return counts.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(keep).map(entry -> entry.getKey() + " " + entry.getValue()).toList();
    }

    private static Predicate<Instant> between(String start, String end) {
        return at -> !at.isBefore(Instant.parse(start)) && at.isBefore(Instant.parse(end));
    }

    /** The lesson's episode 7 with a hard cut: three places, 60 titles on four shards, many of them equal. */
    @Test
    void fourShardsReadLikeOneList() throws Exception {
        var random = new Random(11);
        var loans = new ArrayList<Loan>();
        for (int i = 0; i < 400; i++) {
            var at = Instant.parse(NOW).minus(Duration.ofMinutes((long) (Math.pow(random.nextDouble(), 3) * 60 * 24 * 6)));
            loans.add(new Loan("t" + random.nextInt(60), at, Instant.parse(NOW)));
        }
        counting.count(loans, MARK);
        try (var three = new Instance(settings, clock, 3, Kafka.shared().address(), null)) {
            assertThat(three.publisher.publish()).isTrue();
        }

        Predicate<Instant> ever = at -> true;
        var windows = Map.of("last-60-minutes", between("2026-12-30T13:08:00Z", "2026-12-30T14:08:00Z"),
                "today", between("2026-12-30T00:00:00Z", "2026-12-31T00:00:00Z"),
                "this-month", between("2026-12-01T00:00:00Z", "2027-01-01T00:00:00Z"), "ever", ever);
        for (var window : windows.entrySet()) {
            var board = sent("board:" + window.getKey());
            assertThat(board.order()).as(window.getKey()).isEqualTo(top(loans, window.getValue(), 3)).hasSize(3);
            assertThat(board.json().required("loans").asLong()).as("all, not only the listed titles'")
                    .isEqualTo(loans.stream().filter(loan -> window.getValue().test(loan.loanedAt())).count());
            assertThat(board.json().required("countedUpTo").asString()).isEqualTo(MARK);
            assertThat(board.json().required("computedAt").asString()).isEqualTo(NOW);
        }
        assertThat(sent("board:ever").json().required("start").isNull()).isTrue();
        assertThat(sent("board:last-60-minutes").json().required("start").asString()).isEqualTo("2026-12-30T13:08:00.000Z");
        assertThat(sent("sheet:day:2026-12-29").order()).isEqualTo(top(loans, between("2026-12-29T00:00:00Z", "2026-12-30T00:00:00Z"), 3));
        assertThat(sent("sheet:hour:2026-12-30T13Z").order()).isEqualTo(top(loans, between("2026-12-30T13:00:00Z", "2026-12-30T14:00:00Z"), 3));
        everyRecordFitsItsSchema();
    }

    private void everyRecordFitsItsSchema() throws Exception {
        for (var sent : Sent.all(snapshots)) {
            if (sent.text() == null) {
                continue;
            }
            var schema = Files.readString(Path.of("../contracts/events/" + sent.key().split(":")[0] + ".schema.json"));
            assertThat(SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(schema, InputFormat.JSON)
                    .validate(sent.text(), InputFormat.JSON)).as(sent.key()).isEmpty();
            assertThat(sent.json().required("revision").asLong()).as("in the header, too").isEqualTo(sent.revision());
        }
    }

    /** Sheets, boards, the list, the operator's figures; all of one revision. */
    @Test
    void theOrder() {
        counting.mark(MARK);
        assertThat(one.publisher.publish()).isTrue();
        var keys = Sent.all(snapshots).stream().map(Sent::key).toList();
        assertThat(keys).hasSize(34 + 6).startsWith("sheet:hour:2026-12-30T13Z").endsWith("sheet:month:2026-10", "board:last-60-minutes",
                "board:today", "board:this-month", "board:ever", "sheets", "counting");
        assertThat(Sent.all(snapshots)).extracting(Sent::revision).containsOnly(1L);
        assertThat(sent("sheets").json().required("sheets")).hasSize(34);
        assertThat(sent("sheet:day:2026-12-29").json().required("loans").asLong()).as("there also with no loans").isZero();
    }

    /** In <i>ever</i> at once; in the other windows, their totals too, when its minute, day and month begin. */
    @Test
    void aLoanDatedAheadWaits() {
        clock.set(Instant.parse("2026-12-31T23:59:30.000Z"));
        counting.count(Stream.of(loans("x", 2, "2026-12-31T23:59:10.000Z", "2026-12-31T23:59:30.000Z"),
                loans("x", 5, "2027-01-01T00:00:20.000Z", "2026-12-31T23:59:30.000Z")).flatMap(List::stream).toList(), "2026-12-31T23:59:29.000Z");
        one.publisher.publish();
        for (var window : Window.values()) {
            isOnTheBoard(window, window == Window.EVER ? 7 : 2);
        }
        clock.set(Instant.parse("2027-01-01T00:00:30.000Z"));
        one.publisher.publish();
        isOnTheBoard(Window.LAST_60_MINUTES, 7);
        isOnTheBoard(Window.TODAY, 5);
        isOnTheBoard(Window.THIS_MONTH, 5);
        isOnTheBoard(Window.EVER, 7);
    }

    private void isOnTheBoard(Window window, long loans) {
        var board = sent(window.key());
        assertThat(board.titles()).as(window.text()).isEqualTo(Map.of("x", loans));
        assertThat(board.json().required("loans").asLong()).as(window.text() + ", the total").isEqualTo(loans);
    }

    // ---------------------------------------------------------------- never without a shard

    /** Until every partition has a mark, nobody can say how far the figures go. */
    @Test
    void notBeforeEveryPartitionHasAMark() {
        counting.count(one.shards.of(0), 0, loans("x", 3, NOW, NOW), Instant.parse(MARK));
        counting.count(one.shards.of(1), 1, List.of(), Instant.parse(MARK));
        counting.count(one.shards.of(3), 3, List.of(), Instant.parse(MARK));
        assertThatThrownBy(one.publisher::publish).isInstanceOf(Publisher.NotNow.class).hasMessageContaining("[2]");
        assertThat(Sent.all(snapshots)).isEmpty();
        counting.count(one.shards.of(2), 2, List.of(), Instant.parse("2026-12-30T14:07:31.000Z"));
        assertThat(one.publisher.publish()).isTrue();
        assertThat(sent("board:ever").json().required("countedUpTo").asString()).as("the oldest mark").isEqualTo("2026-12-30T14:07:31.000Z");
    }

    @Test
    void neverWithoutAShard() throws Exception {
        counting.count(Stream.of("a", "b", "c", "d", "e", "f", "g").flatMap(title -> loans(title, 2, NOW, NOW).stream()).toList(), MARK);
        assertThat(one.publisher.publish()).isTrue();
        var before = Sent.newest(snapshots);
        assertThat(before.get("board:ever").titles()).hasSize(7);

        clock.forward(Duration.ofMinutes(1));
        shut(2);
        assertThatThrownBy(one.publisher::publish).isInstanceOf(RuntimeException.class);
        assertThat(Sent.newest(snapshots)).isEqualTo(before);
        open(2);
        assertThat(one.publisher.publish()).isTrue();
        assertThat(sent("board:ever").titles()).isEqualTo(before.get("board:ever").titles());
        assertThat(sent("board:ever").revision()).isGreaterThan(before.get("board:ever").revision());
    }

    /** It goes after the boards were read and before the sheets are: the boards don't go out either. */
    @Test
    void aShardThatGoesInTheMiddle() {
        counting.count(loans("x", 2, "2026-12-29T15:20:00.000Z", NOW), MARK);
        var broken = instance(1000, new ShardReader(TIME, settings.properties()) {
            @Override
            SheetParts sheets(Shard shard, Collection<SheetSpan> sheets) {
                if (shard.index() == 3) {
                    shut(3);
                }
                return super.sheets(shard, sheets);
            }
        });
        assertThatThrownBy(broken.publisher::publish).isInstanceOf(RuntimeException.class);
        assertThat(Sent.all(snapshots)).isEmpty();
        assertThat(new Books(one.shards.of(0)).number("SELECT count(*) FROM published")).isZero();
    }

    private void shut(int shard) {
        database(shard, false);
    }

    private void open(int shard) {
        database(shard, true);
    }

    private void database(int shard, boolean open) {
        var name = settings.shards().get(shard).substring(settings.shards().get(shard).lastIndexOf('/') + 1);
        try (var connection = Postgres.as("postgres", "postgres", "postgres"); var statement = connection.createStatement()) {
            statement.execute("ALTER DATABASE " + name + " ALLOW_CONNECTIONS " + open);
            if (!open) {
                statement.execute("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '" + name + "'");
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---------------------------------------------------------------- one at a time (gap 10)

    /** A reader that stops before the boards or before the sheets, on shard 1, until it is told to go on. */
    private final class Frozen extends ShardReader {

        final CountDownLatch there = new CountDownLatch(1);
        final CountDownLatch goOn = new CountDownLatch(1);
        private final boolean beforeTheSheets;

        Frozen(boolean beforeTheSheets) {
            super(TIME, settings.properties());
            this.beforeTheSheets = beforeTheSheets;
        }

        private void stop(Shard shard, boolean here) {
            if (here && shard.index() == 1) {
                there.countDown();
                try {
                    goOn.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        @Override
        Optional<Boards> boards(Shard shard, Instant now, List<SheetSpan> sheets) {
            stop(shard, !beforeTheSheets);
            return super.boards(shard, now, sheets);
        }

        @Override
        SheetParts sheets(Shard shard, Collection<SheetSpan> sheets) {
            stop(shard, beforeTheSheets);
            return super.sheets(shard, sheets);
        }
    }

    @Test
    void whileOnePublishesTheOtherDoesNot() throws Exception {
        counting.mark(MARK);
        var frozen = new Frozen(true);
        var slow = instance(1000, frozen);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var publishing = threads.submit(slow.publisher::publish);
            assertThat(frozen.there.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(one.publisher.publish()).isFalse();
            frozen.goOn.countDown();
            assertThat(publishing.get(20, TimeUnit.SECONDS)).isTrue();
            assertThat(Sent.all(snapshots)).extracting(Sent::revision).as("the other didn't even draw one").containsOnly(1L);
            assertThat(one.publisher.publish()).isTrue();
        } finally {
            frozen.goOn.countDown();
        }
    }

    /** Frozen until Postgres ended its session: somebody else has published since, and it notices before it sends anything. */
    @Test
    void whoHasLostTheLockGoesNoFurther() throws Exception {
        losesItsLock(false);
        assertThat(Sent.all(snapshots)).extracting(Sent::revision).containsOnly(2L);
    }

    /** Lost while the sheets were read: it may still send, but its revision is the lower one, and it can't note anything. */
    @Test
    void whoLosesTheLockLaterHasTheLowerRevision() throws Exception {
        losesItsLock(true);
        assertThat(Sent.all(snapshots)).filteredOn(sent -> sent.key().equals("sheets")).extracting(Sent::revision).containsExactly(2L, 1L);
    }

    private void losesItsLock(boolean beforeTheSheets) throws Exception {
        counting.mark(MARK);
        var frozen = new Frozen(beforeTheSheets);
        var slow = instance(1000, frozen);
        var books = new Books(one.shards.of(0));
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var publishing = threads.submit(slow.publisher::publish);
            assertThat(frozen.there.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(books.number("SELECT count(pg_terminate_backend(pid)) FROM pg_locks WHERE locktype = 'advisory' AND database = "
                    + "(SELECT oid FROM pg_database WHERE datname = current_database())")).isEqualTo(1);
            await().atMost(Duration.ofSeconds(10)).until(one.publisher::publish);
            frozen.goOn.countDown();
            assertThatThrownBy(() -> publishing.get(20, TimeUnit.SECONDS)).hasCauseInstanceOf(RuntimeException.class);
        } finally {
            frozen.goOn.countDown();
        }
        assertThat(books.rows("SELECT DISTINCT revision FROM published")).containsExactly("(2)");
    }

    /** Another instance's clock is ahead, and has moved a window on: it never goes back. */
    @Test
    void aWindowThatIsFurtherOn() {
        counting.mark(MARK);
        new Books(one.shards.of(2)).window(Instant.parse("2026-12-30T14:08:00Z"));
        assertThatThrownBy(one.publisher::publish).isInstanceOf(Publisher.NotNow.class).hasMessageContaining("shard 2");
        assertThat(Sent.all(snapshots)).isEmpty();
        clock.set(Instant.parse("2026-12-30T14:08:00.000Z"));
        assertThat(one.publisher.publish()).isTrue();
        for (var shard : one.shards.all()) {
            assertThat(new Books(shard).rows("SELECT minute = '2026-12-30T14:08:00Z' FROM window_position")).containsExactly("(t)");
        }
    }

    // ---------------------------------------------------------------- Kafka (gap 11)

    /** 40 records that nobody takes: a second for all of them, not for each. */
    @Test
    void aTopicThatIsNotThere() {
        counting.mark(MARK);
        Kafka.shared().delete(snapshots);
        long began = System.nanoTime();
        assertThatThrownBy(one.publisher::publish).isInstanceOf(Publisher.NotAllTaken.class);
        assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(5));
        assertThat(new Books(one.shards.of(0)).number("SELECT count(*) FROM published")).isZero();
        Kafka.shared().declare(snapshots, 1, Map.of());
        await().atMost(Duration.ofSeconds(20)).ignoreExceptions().until(one.publisher::publish);
        assertThat(sent("sheets").json().required("sheets")).hasSize(34);
        assertThat(Sent.newest(snapshots)).as("every sheet that the list names").hasSize(40);
    }

    @Test
    void withoutKafka() {
        counting.mark(MARK);
        try (var away = new Instance(settings, clock, 1000, "127.0.0.1:1", null)) {
            long began = System.nanoTime();
            assertThatThrownBy(away.publisher::publish).isInstanceOf(KafkaAway.class);
            assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(4));
        }
        assertThat(one.publisher.publish()).as("the lock is free again").isTrue();
    }

    /** Kafka takes all but one changed sheet: that one goes out the next time, the others don't. */
    @Test
    void aSheetThatWasNotTaken() {
        counting.count(loans("x", 3, "2026-12-29T15:20:00.000Z", NOW), MARK);
        one.publisher.publish();
        counting.count(loans("x", 2, "2026-12-29T15:20:00.000Z", NOW), MARK);
        one.refused = Set.of("sheet:day:2026-12-29");
        assertThatThrownBy(one.publisher::publish).isInstanceOf(Publisher.NotAllTaken.class);
        assertThat(keysOf(2)).startsWith("sheet:hour:2026-12-29T15Z", "board:last-60-minutes").hasSize(7);
        one.refused = Set.of();
        one.publisher.publish();
        assertThat(keysOf(3)).startsWith("sheet:day:2026-12-29", "board:last-60-minutes").hasSize(7);
        assertThat(sent("sheet:day:2026-12-29").titles()).isEqualTo(Map.of("x", 5L));
        one.publisher.publish();
        assertThat(keysOf(4)).hasSize(6);
    }

    /** Else a sheet that has left the list would stay in the topic for ever. */
    @Test
    void aTombstoneThatWasNotTaken() {
        counting.mark(MARK);
        one.publisher.publish();
        clock.set(Instant.parse("2026-12-30T15:00:00.000Z"));
        one.refused = Set.of("sheet:hour:2026-12-29T14Z");
        assertThatThrownBy(one.publisher::publish).isInstanceOf(Publisher.NotAllTaken.class);
        assertThat(sent("sheet:hour:2026-12-29T14Z").text()).isNotNull();
        one.refused = Set.of();
        one.publisher.publish();
        assertThat(keysOf(3)).endsWith("counting", "sheet:hour:2026-12-29T14Z").hasSize(7);
        assertThat(sent("sheet:hour:2026-12-29T14Z").text()).isNull();
        one.publisher.publish();
        assertThat(keysOf(4)).hasSize(6);
    }

    // ---------------------------------------------------------------- sheets (gap 12)

    /** A late loan: its hour, day and month go out again, and nothing else. The list says so, and names the others' old revision. */
    @Test
    void onlySheetsThatChanged() throws Exception {
        counting.count(loans("x", 3, "2026-12-29T15:20:00.000Z", "2026-12-29T15:20:01.000Z"), MARK);
        assertThat(one.publisher.publish()).isTrue();
        assertThat(one.publisher.publish()).isTrue();
        assertThat(keysOf(2)).as("nothing new").noneMatch(key -> key.startsWith("sheet:"));

        clock.forward(Duration.ofSeconds(4));
        counting.count(loans("x", 2, "2026-12-29T15:20:00.000Z", NOW), "2026-12-30T14:07:44.000Z");
        assertThat(one.publisher.publish()).isTrue();
        assertThat(keysOf(3)).filteredOn(key -> key.startsWith("sheet:")).containsExactly("sheet:hour:2026-12-29T15Z", "sheet:day:2026-12-29");
        var day = sent("sheet:day:2026-12-29");
        assertThat(day.titles()).isEqualTo(Map.of("x", 5L));
        assertThat(day.json().required("cameInLater").asLong()).isEqualTo(2);
        assertThat(day.json().required("status").asString()).isEqualTo("open");
        assertThat(day.json().required("openUntilDay").asString()).isEqualTo("2027-01-05");
        assertThat(day.json().required("countedUpTo").asString()).isEqualTo("2026-12-30T14:07:44.000Z");
        var revisions = new TreeMap<String, Long>();
        var newest = Sent.newest(snapshots);
        newest.get("sheets").json().required("sheets").forEach(sheet -> {
            var key = "sheet:" + sheet.required("kind").asString() + ":" + sheet.required("id").asString();
            revisions.put(key, sheet.required("revision").asLong());
            assertThat(sheet.required("loans")).as(key).isEqualTo(newest.get(key).json().required("loans"));
        });
        assertThat(revisions).containsEntry("sheet:day:2026-12-29", 3L).containsEntry("sheet:day:2026-12-28", 1L).hasSize(34);
        everyRecordFitsItsSchema();
    }

    private List<String> keysOf(long revision) {
        return Sent.all(snapshots).stream().filter(sent -> sent.revision() == revision).map(Sent::key).toList();
    }

    /** What an instance without its lock may have sent is put right after ten minutes at the latest. */
    @Test
    void allOfThemAfterTenMinutes() {
        counting.mark(MARK);
        one.publisher.publish();
        clock.forward(Duration.ofMinutes(10).minusMillis(1));
        one.publisher.publish();
        assertThat(keysOf(2)).hasSize(6);
        clock.forward(Duration.ofMillis(1));
        one.publisher.publish();
        assertThat(keysOf(3)).hasSize(40);
    }

    /** At the full hour one comes and the oldest goes, with a tombstone. */
    @Test
    void aSheetThatLeavesTheList() {
        counting.count(loans("x", 3, NOW, NOW), MARK);
        one.publisher.publish();
        clock.set(Instant.parse("2026-12-30T15:00:00.000Z"));
        counting.mark("2026-12-30T14:59:59.000Z");
        one.publisher.publish();
        assertThat(sent("sheet:hour:2026-12-30T14Z").titles()).isEqualTo(Map.of("x", 3L));
        var gone = sent("sheet:hour:2026-12-29T14Z");
        assertThat(gone.text()).isNull();
        assertThat(gone.revision()).isEqualTo(2);
        assertThat(keysOf(2)).endsWith("counting", "sheet:hour:2026-12-29T14Z");
        one.publisher.publish();
        assertThat(keysOf(3)).as("once").hasSize(6);
    }

    /** The clock is moved: 7 days and 5 minutes after its end a day is final, by the mark and not by the clock. */
    @Test
    void aDayBecomesFinal() {
        counting.count(loans("x", 3, "2026-12-29T15:20:00.000Z", NOW), MARK);
        one.publisher.publish();
        clock.set(Instant.parse("2027-01-06T00:30:00.000Z"));
        counting.mark("2027-01-06T00:04:59.999Z");
        one.publisher.publish();
        assertThat(sent("sheet:day:2026-12-29").json().required("status").asString()).isEqualTo("open");
        counting.mark("2027-01-06T00:05:00.000Z");
        one.publisher.publish();
        assertThat(sent("sheet:day:2026-12-29").json().required("status").asString()).isEqualTo("final");
        assertThat(sent("sheet:day:2026-12-30").json().required("status").asString()).isEqualTo("open");
        assertThat(statusInTheList("2026-12-29")).isEqualTo("final");
    }

    private String statusInTheList(String id) {
        for (var sheet : sent("sheets").json().required("sheets")) {
            if (sheet.required("id").asString().equals(id)) {
                return sheet.required("status").asString();
            }
        }
        throw new AssertionError("no sheet " + id);
    }

    /** On one shard, in the middle of yesterday: yesterday, its hours, both months and ever are incomplete, today isn't. */
    @Test
    void lostLoansMakeItIncomplete() {
        counting.mark(MARK);
        one.publisher.publish();
        assertThat(sent("board:ever").json().required("incomplete").asBoolean()).isFalse();
        counting.gap(3, "2026-12-29T10:30:00.000Z", "2026-12-29T12:00:00.000Z");
        one.publisher.publish();
        assertThat(keysOf(2)).filteredOn(key -> key.startsWith("sheet:")).as("those of the last 24 hours that it touches: none")
                .containsExactly("sheet:day:2026-12-29");
        assertThat(sent("sheet:day:2026-12-29").json().required("status").asString()).isEqualTo("incomplete");
        assertThat(statusInTheList("2026-12-29")).isEqualTo("incomplete");
        assertThat(statusInTheList("2026-12-28")).isEqualTo("open");
        assertThat(sent("board:ever").json().required("incomplete").asBoolean()).isTrue();
        assertThat(sent("board:this-month").json().required("incomplete").asBoolean()).isTrue();
        assertThat(sent("board:today").json().required("incomplete").asBoolean()).isFalse();
        assertThat(sent("board:last-60-minutes").json().required("incomplete").asBoolean()).isFalse();
    }

    // ---------------------------------------------------------------- facts and the operator's figures

    @Test
    void whatItSaysItDid() throws Exception {
        counting.count(Stream.of("a", "b", "c").flatMap(title -> loans(title, 2, NOW, NOW).stream()).toList(), MARK);
        one.publisher.publish();
        assertThat(sent("board:today").facts()).as("the first: no loans since the last one").singleElement().asString()
                .matches("merged: Merged from 4 shards: \\d \\+ \\d \\+ \\d \\+ \\d of the first 3 titles");
        assertThat(sent("board:this-month").json().required("waiting").asLong()).isZero();

        // Ten seconds later: 1,200 loans more on partition 2, whose shard also skipped 2 repeats.
        var db = one.shards.of(2).db();
        clock.forward(Duration.ofSeconds(10));
        db.sql("UPDATE tallies SET loans = loans + 1200, row_updates = row_updates + 65, repeats = repeats + 2").update();
        counting.mark("2026-12-30T14:07:52.000Z");
        one.publisher.publish();
        assertThat(sent("board:last-60-minutes").facts().subList(1, 4)).containsExactly(
                "rows: 1,200 loans since the last publication became 65 row updates",
                "window-moved: The window moved at 14:07: 13:07 left, 14:07 came in",
                "repeats: 2 requests in the last minute were repeats and not counted again");
        var counting = sent("counting").json();
        assertThat(counting.required("partitions").get(2).required("loansPerSecond").asDouble()).isEqualTo(120.0);
        assertThat(counting.required("partitions").get(2).required("rowsPerSecond").asDouble()).isCloseTo(6.5, within(0.001));
        assertThat(counting.required("partitions").get(1).required("loansPerSecond").asDouble()).isZero();
        assertThat(counting.required("repeats").toString()).isEqualTo("{\"requests\":2,\"lastMinute\":2}");

        // Another instance publishes in between: then this one doesn't know what came since the last publication.
        var other = instance(1000, null);
        other.publisher.publish();
        assertThat(sent("board:today").facts()).noneMatch(fact -> fact.startsWith("rows") || fact.startsWith("repeats"));
        db.sql("UPDATE tallies SET loans = loans + 5").update();
        one.publisher.publish();
        assertThat(sent("board:today").facts()).noneMatch(fact -> fact.startsWith("rows"));

        clock.forward(Duration.ofSeconds(61));
        one.publisher.publish();
        assertThat(sent("counting").json().required("repeats").toString()).isEqualTo("{\"requests\":2,\"lastMinute\":0}");
        everyRecordFitsItsSchema();
    }

    /** As after an error: with a new producer, and nothing said that rests on what was remembered. */
    @Test
    void whatItHasForgotten() {
        counting.mark(MARK);
        one.publisher.publish();
        one.shards.of(2).db().sql("UPDATE tallies SET loans = loans + 5, repeats = repeats + 1").update();
        one.publisher.forget();
        assertThat(one.publisher.publish()).isTrue();
        assertThat(sent("board:today").facts()).isEmpty();
        assertThat(sent("counting").json().required("repeats").toString()).isEqualTo("{\"requests\":1,\"lastMinute\":0}");
    }

    /** Partition 2: three loans and a marker are counted, two more belong to a transaction that is still open. */
    @Test
    void aTransactionThatIsStillOpen() throws Exception {
        try (var done = transactional("a"); var open = transactional("b")) {
            done.beginTransaction();
            for (int i = 0; i < 3; i++) {
                done.send(new ProducerRecord<>(settings.loans(), 2, "x", "{}"));
            }
            done.commitTransaction();
            try (var admin = Kafka.shared().admin()) {                      // it returns before its marker is written
                var end = Map.of(new TopicPartition(settings.loans(), 2), OffsetSpec.latest());
                await().atMost(Duration.ofSeconds(10)).until(() ->
                        admin.listOffsets(end).all().get().values().iterator().next().offset() == 4);
            }
            open.beginTransaction();
            open.send(new ProducerRecord<>(settings.loans(), 2, "x", "{}")).get(10, TimeUnit.SECONDS);
            open.send(new ProducerRecord<>(settings.loans(), 2, "x", "{}")).get(10, TimeUnit.SECONDS);
            counting.mark(MARK);
            counting.count(one.shards.of(2), 2, loans("x", 4, NOW, NOW), null);
            clock.forward(Duration.ofSeconds(4));
            for (int partition : List.of(0, 1, 3)) {
                counting.count(one.shards.of(partition), partition, List.of(), Instant.parse("2026-12-30T14:07:45.000Z"));
            }
            one.publisher.publish();
            var partition = sent("counting").json().required("partitions").get(2);
            assertThat(partition.required("position").asLong()).isEqualTo(4);
            assertThat(partition.required("end").asLong()).isEqualTo(6);
            assertThat(partition.required("waiting").asLong()).isEqualTo(2);
            assertThat(partition.required("held").asBoolean()).isTrue();
            assertThat(sent("board:today").json().required("waiting").asLong()).isEqualTo(2);
            assertThat(sent("board:today").facts()).contains("held: Counted up to 14:07:40 because a transaction on partition 2 is still open");
            open.commitTransaction();
        }
        one.publisher.publish();
        var partition = sent("counting").json().required("partitions").get(2);
        assertThat(partition.required("waiting").asLong()).as("its marker, too").isEqualTo(3);
        assertThat(partition.required("held").asBoolean()).isFalse();
        assertThat(sent("board:today").facts()).noneMatch(fact -> fact.startsWith("held"));
    }

    private KafkaProducer<String, String> transactional(String name) {
        var producer = new KafkaProducer<>(Map.<String, Object>of("bootstrap.servers", Kafka.shared().address(), "transactional.id",
                settings.loans() + name), new StringSerializer(), new StringSerializer());
        producer.initTransactions();
        return producer;
    }

    /** All of them are counted, the latest 20 of all shards are named. */
    @Test
    void whatWasSetAside() throws Exception {
        for (int i = 0; i < 25; i++) {
            one.shards.of(i % 4).db().sql("""
                    INSERT INTO set_aside (partition, first_offset, last_offset, request_key, copy, loans, reason, loaned_from, loaned_to, set_aside_at)
                    VALUES (?, ?, ?, ?, 'c', 1, ?, '2026-11-02T00:00:00Z', '2026-11-02T01:00:00Z', '2026-12-01T00:00:00Z'::timestamptz + ? * interval '1 minute')""")
                    .params(i % 4, i, i, i % 2 == 0 ? "desk-" + i + ":key:f" : null, i % 2 == 0 ? "refused-by-database" : "unreadable", i).update();
        }
        counting.gap(1, "2026-11-02T00:00:00.000Z", "2026-11-03T00:00:00.000Z");
        one.shards.of(2).db().sql("""
                INSERT INTO gaps (partition, reason, from_offset, to_offset, loaned_from, loaned_to, noticed_at)
                VALUES (2, 'topic-recreated', 30, NULL, '2026-11-02T00:00:00Z', '2026-11-03T00:00:00Z', '2026-12-30T14:07:43Z')""").update();
        counting.mark(MARK);
        one.publisher.publish();
        var setAside = sent("counting").json().required("setAside");
        assertThat(setAside.required("count").asLong()).isEqualTo(25);
        assertThat(setAside.required("latest")).hasSize(20);
        assertThat(setAside.required("latest").get(0).toString()).isEqualTo("{\"partition\":0,\"firstOffset\":24,\"lastOffset\":24,"
                + "\"deskId\":\"desk-24\",\"loans\":1,\"reason\":\"refused-by-database\",\"at\":\"2026-12-01T00:24:00.000Z\"}");
        assertThat(setAside.required("latest").get(1).required("deskId").isNull()).isTrue();
        assertThat(setAside.required("latest").get(19).required("firstOffset").asLong()).isEqualTo(5);
        var gaps = sent("counting").json().required("gaps");
        assertThat(gaps.required("count").asLong()).isEqualTo(2);
        assertThat(gaps.required("latest").get(0).required("toOffset").isNull()).isTrue();
        assertThat(gaps.required("latest").get(1).required("toOffset").asLong()).isEqualTo(9);
        everyRecordFitsItsSchema();
    }
}
