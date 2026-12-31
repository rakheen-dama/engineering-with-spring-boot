package com.engineeringwithspringboot.showcase.topk.loaningest.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loaningest.kafka.Producers.Named;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.OutageLog;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused.Code;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.KafkaException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.helpers.NOPLogger;

/** contracts/events.md, "Sixteen producers" (gaps 6 and 14), with Kafka played by the test. */
class ProducersTest {

    private static final Duration SECOND = Duration.ofSeconds(1);

    private final ExecutorService desks = Executors.newVirtualThreadPerTaskExecutor();
    private Producers producers;

    @AfterEach
    void stop() {
        desks.shutdownNow();
        producers.stop();
    }

    @Test
    void openedSideBySideWithNamesThatStayTheSame() {
        var together = new CyclicBarrier(3);                  // passed only if all three are being opened at once
        var opened = new ConcurrentLinkedQueue<String>();
        pool(3, name -> {
            meet(together);
            opened.add(name);
            return new MockProducer<>();
        });
        producers.openAll();
        producers.openAll();
        awaitOpen(3);
        assertThat(opened).containsExactlyInAnyOrder("n-0", "n-1", "n-2");
    }

    @Test
    void notReadyUntilAllHaveBeenOpen() {
        var last = new CountDownLatch(1);
        pool(2, name -> {
            if (name.equals("n-1")) {
                wait(last);
            }
            return new MockProducer<>();
        });
        assertThat(refusal(() -> producers.take(SECOND))).isEqualTo(Code.NOT_RECORDED);
        try {
            producers.openAll();
            awaitOpen(1);
            assertThat(producers.ready()).isFalse();
        } finally {
            last.countDown();
        }
        awaitOpen(2);
        assertThat(producers.ready()).isTrue();
        producers.broken(producers.take(SECOND));
        assertThat(producers.ready()).as("with one of them broken").isTrue();
    }

    @Test
    void firstComeFirstServed() {
        open(1);
        for (int round = 0; round < 20; round++) {
            var named = producers.take(SECOND);
            var served = new ConcurrentLinkedQueue<Integer>();
            var waiting = new ArrayList<Future<?>>();
            for (int desk = 0; desk < 10; desk++) {
                int nth = desk;
                waiting.add(desks.submit(() -> {
                    var mine = producers.take(Duration.ofSeconds(10));
                    served.add(nth);
                    producers.giveBack(mine);
                }));
                awaitWaiting(desk + 1);
            }
            producers.giveBack(named);
            waiting.forEach(ProducersTest::ended);
            assertThat(served).containsExactlyElementsOf(IntStream.range(0, 10).boxed().toList());
        }
    }

    /** Whoever comes now doesn't go before those that wait: a producer goes straight to the first of them. */
    @Test
    void nobodyOvertakes() {
        open(1);
        var named = producers.take(SECOND);
        var first = desks.submit(() -> producers.take(Duration.ofSeconds(10)));
        awaitWaiting(1);
        producers.giveBack(named);
        assertThat(refusal(() -> producers.take(Duration.ofMillis(50)))).isNotNull();
        assertThat(ended(first)).isEqualTo(named);
    }

    @Test
    void neverTwoWithTheSameOne() {
        open(4);
        var inUse = new ConcurrentLinkedQueue<String>();
        var most = new AtomicInteger();
        var all = IntStream.range(0, 200).mapToObj(n -> desks.submit(() -> {
            var named = producers.take(Duration.ofSeconds(20));
            assertThat(inUse).doesNotContain(named.transactionalId());
            inUse.add(named.transactionalId());
            most.accumulateAndGet(inUse.size(), Math::max);
            Thread.sleep(1);
            inUse.remove(named.transactionalId());
            if (n % 10 == 0) {
                producers.broken(named);
            } else {
                producers.giveBack(named);
            }
            return null;
        })).toList();
        all.forEach(ProducersTest::ended);
        assertThat(most.get()).isLessThanOrEqualTo(4);
        awaitOpen(4);
    }

    @Test
    void busyOnlyIfSomebodyElseWasDone() {
        open(2);
        var kept = producers.take(SECOND);
        var other = producers.take(SECOND);
        assertThat(refusal(() -> producers.take(Duration.ofMillis(100)))).as("nobody commits").isEqualTo(Code.NOT_RECORDED);

        var first = desks.submit(() -> producers.take(Duration.ofSeconds(10)));
        awaitWaiting(1);
        var second = desks.submit(() -> refusal(() -> producers.take(Duration.ofMillis(500))));
        awaitWaiting(2);
        producers.giveBack(other);
        ended(first);
        assertThat(ended(second)).as("one was committed while it waited, and somebody before it got the producer").isEqualTo(Code.BUSY);
        assertThat(refusal(() -> producers.take(Duration.ofMillis(100)))).as("before it came doesn't count").isEqualTo(Code.NOT_RECORDED);
        assertThat(kept).isNotNull();
    }

    /** The one whose producer broke goes on at once, also while opening it again takes for ever; the next one gets it. */
    @Test
    void openedAgainByAnother() {
        var kafkaIsBack = new CountDownLatch(1);
        var opened = new AtomicInteger();
        pool(1, name -> {
            if (opened.incrementAndGet() > 1) {
                wait(kafkaIsBack);
            }
            return new MockProducer<>();
        });
        producers.openAll();
        awaitOpen(1);
        var named = producers.take(SECOND);
        try {
            assertThat(desks.submit(() -> producers.broken(named))).succeedsWithin(SECOND);
            await().atMost(SECOND).until(() -> opened.get() == 2);
            assertThat(((MockProducer<?, ?>) named.producer()).closed()).as("closed before its name is used again").isTrue();
            assertThat(producers.open()).isZero();
            assertThat(producers.ready()).isFalse();
        } finally {
            kafkaIsBack.countDown();
        }
        awaitOpen(1);
        var again = producers.take(SECOND);
        assertThat(again.transactionalId()).isEqualTo(named.transactionalId());
        assertThat(again.producer()).isNotSameAs(named.producer());
    }

    /** Whoever waits is told as soon as there is nothing left to wait for. */
    @Test
    void noneOpenAnyMore() {
        var never = new CountDownLatch(1);
        var opened = new AtomicInteger();
        pool(2, name -> {
            if (opened.incrementAndGet() > 2) {
                wait(never);
            }
            return new MockProducer<>();
        });
        producers.openAll();
        awaitOpen(2);
        try {
            var one = producers.take(SECOND);
            var other = producers.take(SECOND);
            var waiting = desks.submit(() -> refusal(() -> producers.take(Duration.ofMinutes(1))));
            awaitWaiting(1);
            producers.broken(one);
            assertThat(waiting.isDone()).isFalse();
            producers.broken(other);
            assertThat(waiting).succeedsWithin(SECOND).isEqualTo(Code.NOT_RECORDED);
            assertThat(desks.submit(() -> refusal(() -> producers.take(Duration.ofMinutes(1))))).succeedsWithin(SECOND).isEqualTo(Code.NOT_RECORDED);
        } finally {
            never.countDown();
        }
    }

    @Test
    void triedAgainOnceASecondUntilItWorks() {
        var tries = new ConcurrentLinkedQueue<Long>();
        pool(1, name -> {
            tries.add(System.nanoTime());
            if (tries.size() < 3) {
                throw new KafkaException("not now");
            }
            return new MockProducer<>();
        });
        producers.openAll();
        awaitOpen(1);
        var at = List.copyOf(tries);
        assertThat(at).hasSize(3);
        assertThat(at.get(1) - at.get(0)).isGreaterThanOrEqualTo(TimeUnit.MILLISECONDS.toNanos(950));
    }

    /** One that is interrupted while it waits leaves no gap in the line. */
    @Test
    void whoLeavesTheLineTakesNoneWithThem() {
        open(1);
        var named = producers.take(SECOND);
        var gone = desks.submit(() -> producers.take(Duration.ofMinutes(1)));
        awaitWaiting(1);
        gone.cancel(true);
        awaitWaiting(0);
        producers.giveBack(named);
        assertThat(producers.take(SECOND)).isEqualTo(named);
    }

    @Test
    void closedAtTheEnd() {
        var all = new ConcurrentLinkedQueue<MockProducer<String, String>>();
        pool(3, name -> {
            var producer = new MockProducer<String, String>();
            all.add(producer);
            return producer;
        });
        producers.openAll();
        awaitOpen(3);
        var inUse = producers.take(SECOND);
        producers.stop();
        producers.giveBack(inUse);
        await().atMost(Duration.ofSeconds(5)).until(() -> all.stream().allMatch(MockProducer::closed));
    }

    private void open(int n) {
        pool(n, name -> new MockProducer<>());
        producers.openAll();
        awaitOpen(n);
    }

    private void pool(int n, Producers.Opener kafka) {
        producers = new Producers(kafka, IntStream.range(0, n).mapToObj(i -> "n-" + i).toList(), new OutageLog(NOPLogger.NOP_LOGGER, "Kafka"));
    }

    private void awaitOpen(int n) {
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(1)).until(() -> producers.open() == n);
    }

    private void awaitWaiting(int n) {
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(1)).until(() -> producers.waiting() == n);
    }

    private static Code refusal(Supplier<Named> take) {
        var thrown = catchThrowable(take::get);
        return thrown instanceof Refused refused ? refused.code() : null;
    }

    private static <T> T ended(Future<T> one) {
        try {
            return one.get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static void meet(CyclicBarrier others) {
        try {
            others.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new KafkaException("they were opened one after the other", e);
        }
    }

    private static void wait(CountDownLatch latch) {
        try {
            latch.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
