package com.engineeringwithspringboot.showcase.topk.loaningest.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.App;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.App.Reply;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Kafka;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Passes;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Together;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Kafka isn't there yet, is killed, stands still: with a container of its own and one service that lives through all of it. A
 * desk has its answer within 4 s whatever happens, a 202 is kept, and what is sent again under its key is there whole.
 */
@ExtendWith(OutputCaptureExtension.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class KafkaAwayTest {

    /** The contract's 4 s, and a little for HTTP and a laptop that has other things to do. */
    private static final long LONGEST = 4_400;
    private static final int DESKS = 40;
    private static final int LOANS = 20;

    private static final Kafka KAFKA = Kafka.notStarted();
    private static App app;

    @BeforeAll
    static void withoutKafka() {
        app = new App("KAFKA_BOOTSTRAP_SERVERS=" + KAFKA.address());
    }

    @AfterAll
    static void stop() {
        app.close();
        KAFKA.stop();
    }

    /** Gap 4: the topic is made once Kafka is there, not only if it was there at the start. */
    @Test
    @Order(1)
    void notThereYet() {
        assertThat(app.ready()).isFalse();
        var told = app.handIn("desk-01", "early", App.titles(1));
        assertThat(told.code()).isEqualTo("not-recorded");
        assertThat(told.headers().firstValue("Retry-After")).hasValue("1");
        assertThat(told.millis()).as("at once").isLessThan(500);
        KAFKA.start();
        app.awaitReady();
        assertThat(app.handIn("desk-01", "early", App.titles(1)).status()).isEqualTo(202);
        assertThat(KAFKA.committed("loans")).hasSize(1);
    }

    @Test
    @Order(2)
    void killed(CapturedOutput output) {
        breaks(output, KAFKA::kill, KAFKA::startAgain, 0);
    }

    /** For longer than a transaction may stay open. */
    @Test
    @Order(3)
    void frozen(CapturedOutput output) {
        breaks(output, KAFKA::freeze, KAFKA::goOn, 11);
    }

    private void breaks(CapturedOutput output, Runnable goes, Runnable comesBack, int seconds) {
        int goneBefore = lines(output, "Kafka isn't answering");
        int backBefore = lines(output, "Kafka is back");
        var run = UUID.randomUUID().toString().substring(0, 8);
        var body = App.loans(App.titles(LOANS));
        var accepted = ConcurrentHashMap.<String>newKeySet();
        var open = new ConcurrentLinkedQueue<String>();
        var whileAway = new ConcurrentLinkedQueue<Reply>();
        var all = new ConcurrentLinkedQueue<Reply>();
        var away = new AtomicBoolean();
        var enough = new AtomicBoolean();
        var next = new AtomicInteger();
        List<Future<Object>> desks = Together.start(DESKS, desk -> {
            while (!enough.get()) {
                var key = run + "-" + next.incrementAndGet();
                boolean wasAway = away.get();
                var reply = app.post(Passes.of("desk-01"), key, body);
                all.add(reply);
                if (wasAway) {
                    whileAway.add(reply);
                }
                if (reply.status() == 202) {
                    accepted.add(key);
                } else {
                    open.add(key);
                    pause(100);
                }
            }
            return null;
        });
        boolean gone = false;
        try {
            await("desks are handing in").atMost(Duration.ofSeconds(20)).until(() -> accepted.size() > 200);
            goes.run();
            long began = System.nanoTime();
            gone = true;
            away.set(true);
            await("it isn't ready").atMost(Duration.ofSeconds(5)).until(() -> !app.ready());
            await("no producer is open").atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(100))
                    .until(() -> app.manage("/actuator/prometheus").body().contains("ingest_producers_open 0.0"));
            var told = app.handIn("desk-01", run + "-told", App.titles(1));
            assertThat(told.code()).isEqualTo("not-recorded");
            assertThat(told.millis()).as("at once, though producers are being opened again").isLessThan(500);
            assertThat(app.manage("/actuator/health/liveness").statusCode()).isEqualTo(200);
            await().atMost(Duration.ofSeconds(seconds + 1)).until(() -> System.nanoTime() - began >= seconds * 1_000_000_000L);
            gone = false;
            comesBack.run();
            app.awaitReady();
            int sofar = accepted.size();
            await("desks are handing in again").atMost(Duration.ofSeconds(20)).until(() -> accepted.size() > sofar + 200);
        } finally {
            enough.set(true);
            if (gone) {
                comesBack.run();
            }
        }
        Together.results(desks);

        assertThat(all).extracting(Reply::status).containsOnly(202, 503);
        assertThat(all).filteredOn(reply -> reply.status() == 503).extracting(Reply::code).isSubsetOf("not-recorded", "busy");
        long slowest = all.stream().mapToLong(Reply::millis).max().orElseThrow();
        assertThat(slowest).as("the slowest answer, in ms").isLessThan(LONGEST);
        assertThat(whileAway.stream().map(Reply::code).collect(Collectors.toSet())).contains("not-recorded");

        var again = List.copyOf(open);
        Together.run(8, desk -> {
            for (int i = desk; i < again.size(); i += 8) {
                while (app.post(Passes.of("desk-01"), again.get(i), body).status() != 202) {
                    pause(50);
                }
            }
            return null;
        });
        var copies = KAFKA.committed("loans").stream().filter(r -> Kafka.header(r, "request-key").contains(":" + run + "-"))
                .collect(Collectors.groupingBy(r -> Kafka.header(r, "request-key").split(":")[1],
                        Collectors.groupingBy(r -> Kafka.header(r, "copy"), Collectors.counting())));
        assertThat(copies.keySet()).as("nothing that was accepted is lost").containsAll(accepted).containsAll(again);
        assertThat(copies.values()).allSatisfy(one -> assertThat(one.values()).as("every copy is whole").containsOnly((long) LOANS));
        assertThat(accepted).allSatisfy(key -> assertThat(copies.get(key)).as("no copy that nobody sent").hasSize(1));

        System.out.printf("%d answers, %d of them 503, the slowest after %d ms; %d while it was away%n", all.size(), again.size(),
                slowest, whileAway.size());
        assertThat(lines(output, "Kafka isn't answering")).as("one line when it goes").isEqualTo(goneBefore + 1);
        assertThat(lines(output, "Kafka is back")).as("and one when it returns").isEqualTo(backBefore + 1);
        assertThat(lines(output, "may not have been recorded")).as("and none for each request").isZero();
        assertThat(lines(output, " ERROR ")).isZero();
    }

    private static int lines(CapturedOutput output, String text) {
        return (int) output.getAll().lines().filter(line -> line.contains(text)).count();
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
