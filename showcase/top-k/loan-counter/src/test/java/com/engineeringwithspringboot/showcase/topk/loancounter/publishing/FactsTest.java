package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.loancounter.windows.LastHour;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** contracts/README.md, "Facts", and what an instance remembers for them. */
class FactsTest {

    private static final Instant NOW = Instant.parse("2026-07-30T14:07:42.500Z");

    private final Facts facts = new Facts(ZoneId.of("Europe/London"));
    private final History history = new History();

    private static List<Title> titles(int number) {
        return IntStream.range(0, number).mapToObj(i -> new Title("t" + i, 100 - i)).toList();
    }

    @Test
    void theTexts() {
        assertThat(facts.merged(new Merged(titles(12), List.of(3, 1, 4, 2)))).contains(
                new Fact("merged", "Merged from 4 shards: 3 + 1 + 4 + 2 of the first 10 titles"));
        assertThat(facts.merged(new Merged(titles(1), List.of(1)))).contains(new Fact("merged", "Merged from 1 shard: 1 of the first title"));
        assertThat(facts.merged(new Merged(List.of(), List.of(0, 0)))).isEmpty();
        assertThat(facts.rows(new Tally(1840, 0, 212))).contains(
                new Fact("rows", "1,840 loans since the last publication became 212 row updates"));
        assertThat(facts.rows(new Tally(1, 0, 13))).contains(new Fact("rows", "1 loan since the last publication became 13 row updates"));
        assertThat(facts.rows(new Tally(0, 5, 0))).isEmpty();
        assertThat(facts.repeats(3)).contains(new Fact("repeats", "3 requests in the last minute were repeats and not counted again"));
        assertThat(facts.repeats(1)).contains(new Fact("repeats", "1 request in the last minute was a repeat and not counted again"));
        assertThat(facts.repeats(0)).isEmpty();
        assertThat(facts.windowMoved(new LastHour(Instant.parse("2026-07-30T13:08:00Z")))).as("in the network's time, summer's here").contains(
                new Fact("window-moved", "The window moved at 14:08: 13:08 left, 14:08 came in"));
    }

    private static CountingFigures.Partition partition(int number, Instant mark, boolean held) {
        return new CountingFigures.Partition(number, number, 4, 6, 2, mark, 0, 0, held);
    }

    /** Only if the partition that is held is what the board waits for; two can have the same mark. */
    @Test
    void whoHoldsItUp() {
        var old = NOW.minusSeconds(6);
        assertThat(facts.held(List.of(partition(0, old, false), partition(1, NOW, false), partition(2, old, true)), old, NOW)).contains(
                new Fact("held", "Counted up to 15:07:36 because a transaction on partition 2 is still open"));
        assertThat(facts.held(List.of(partition(0, old, false), partition(2, NOW, true)), old, NOW)).isEmpty();
        var younger = NOW.minusSeconds(5);
        assertThat(facts.held(List.of(partition(0, younger, true)), younger, NOW)).isEmpty();
    }

    private void publish(long revision, int second, long loans, long repeats) {
        history.drew(revision);
        history.published(NOW.plusSeconds(second), List.of(new Tally(loans, repeats, loans / 10)));
    }

    private History.Rate rate(int second, long loans) {
        return history.rate(0, NOW.plusSeconds(second), new Tally(loans, 0, loans / 10));
    }

    @Test
    void perSecond() {
        assertThat(rate(0, 500)).as("the first one").isEqualTo(new History.Rate(0, 0));
        for (int i = 0; i <= 5; i++) {
            publish(i + 1, 2 * i, 100L * i * i, 0);
        }
        assertThat(rate(12, 3600)).as("since the one 10 s ago").isEqualTo(new History.Rate(350, 35));
        assertThat(rate(13, 3600)).as("the nearest that is at least that old").isEqualTo(new History.Rate(318.2, 31.8));
        assertThat(rate(31, 9000)).as("nothing for 21 s: like the first").isEqualTo(new History.Rate(0, 0));
    }

    /** Two instances in turn: what has come since the last publication isn't what has come since one's own. */
    @Test
    void sinceTheLastPublication() {
        var now = List.of(new Tally(150, 0, 15));
        history.drew(1);
        assertThat(history.sinceTheLast(now)).isEqualTo(Tally.NOTHING);
        publish(1, 0, 100, 0);
        history.drew(2);
        assertThat(history.sinceTheLast(now)).isEqualTo(new Tally(50, 0, 5));
        history.drew(3);
        assertThat(history.sinceTheLast(now)).as("2 was ours and came to nothing").isEqualTo(new Tally(50, 0, 5));
        history.drew(5);
        assertThat(history.sinceTheLast(now)).as("4 wasn't").isEqualTo(Tally.NOTHING);
        history.drew(6);
        assertThat(history.sinceTheLast(now)).isEqualTo(Tally.NOTHING);
        publish(6, 8, 150, 0);
        history.drew(7);
        assertThat(history.sinceTheLast(List.of(new Tally(151, 0, 28)))).isEqualTo(new Tally(1, 0, 13));
    }

    @Test
    void repeatsOfTheLastMinute() {
        for (int second = 0; second <= 70; second += 2) {
            publish(second / 2 + 1, second, 0, second);
        }
        assertThat(history.repeatsInTheLastMinute(NOW.plusSeconds(72), List.of(new Tally(0, 72, 0)))).isEqualTo(60);
        assertThat(history.repeatsInTheLastMinute(NOW.plusSeconds(200), List.of(new Tally(0, 200, 0)))).as("nobody knows when they came").isZero();
    }
}
