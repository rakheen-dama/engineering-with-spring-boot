package com.engineeringwithspringboot.showcase.topk.loaningest.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loaningest.IngestProperties;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.OutageLog;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused.Code;
import io.micrometer.tracing.Tracer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.errors.TimeoutException;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.helpers.NOPLogger;
import tools.jackson.databind.json.JsonMapper;

/** When a request is recorded and when nobody can say, with Kafka played by the test. */
class RecorderTest {

    private static final List<LoanEvent> LOANS = List.of(loan("a"), loan("b"), loan("c"));

    private final ConcurrentLinkedDeque<MockProducer<String, String>> opened = new ConcurrentLinkedDeque<>();
    private Producers producers;

    @AfterEach
    void stop() {
        producers.stop();
    }

    /** The answer waits for the commit, not only for the records. */
    @Test
    void notBeforeTheCommitHasReturned() throws Exception {
        var committing = new CountDownLatch(1);
        var kafkaAnswers = new CountDownLatch(1);
        var recorder = recorder(() -> new MockProducer<>(true, null, new StringSerializer(), new StringSerializer()) {
            @Override
            public void commitTransaction() {
                committing.countDown();
                try {
                    kafkaAnswers.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                super.commitTransaction();
            }
        });
        try (var desk = Executors.newVirtualThreadPerTaskExecutor()) {
            var request = desk.submit(() -> recorder.record("k", LOANS));
            try {
                assertThat(committing.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(catchThrowable(() -> request.get(300, TimeUnit.MILLISECONDS))).isInstanceOf(java.util.concurrent.TimeoutException.class);
            } finally {
                kafkaAnswers.countDown();
            }
            assertThat(request).succeedsWithin(Duration.ofSeconds(10));
        }
        assertThat(opened).hasSize(1);
        assertThat(opened.getFirst().history()).hasSize(3);
        assertThat(opened.getFirst().commitCount()).isEqualTo(1);
    }

    @Test
    void aCommitThatNobodyAnswers() {
        var recorder = recorder(RecorderTest::kafka);
        opened.getFirst().commitTransactionException = new TimeoutException("Timeout expired while awaiting EndTxn(true)");
        isNotRecordedAndTheProducerIsReplaced(recorder);
    }

    @Test
    void aSendThatFails() {
        var recorder = recorder(RecorderTest::kafka);
        opened.getFirst().sendException = new TimeoutException("Topic loans not present in metadata after 1000 ms.");
        isNotRecordedAndTheProducerIsReplaced(recorder);
        assertThat(opened.getFirst().commitCount()).isZero();
    }

    /** Sent, and never acknowledged: nothing is committed on the chance that it arrived. */
    @Test
    void recordsThatNobodyAcknowledges() {
        var recorder = recorder(() -> new MockProducer<>(false, null, new StringSerializer(), new StringSerializer()));
        isNotRecordedAndTheProducerIsReplaced(recorder);
        assertThat(opened.getFirst().commitCount()).isZero();
        assertThat(opened.getFirst().uncommittedRecords()).as("of the first request").hasSize(3);
    }

    /** Each send can wait a second for Kafka: none begins after the time is up. */
    @Test
    void sendsThatTakeLong() {
        var sends = new AtomicInteger();
        var recorder = recorder(() -> new MockProducer<>(true, null, new StringSerializer(), new StringSerializer()) {
            @Override
            public synchronized Future<RecordMetadata> send(ProducerRecord<String, String> record) {
                sends.incrementAndGet();
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(200));
                return super.send(record);
            }
        });
        isNotRecordedAndTheProducerIsReplaced(recorder);
        assertThat(sends.get()).as("within 300 ms").isEqualTo(2);
        assertThat(opened.getFirst().commitCount()).isZero();
    }

    /** One that is broken for good (somebody else has its name) isn't used again. */
    @Test
    void aProducerThatCantBegin() {
        var recorder = recorder(RecorderTest::kafka);
        opened.getFirst().fenceProducer();
        isNotRecordedAndTheProducerIsReplaced(recorder);
    }

    private void isNotRecordedAndTheProducerIsReplaced(Recorder recorder) {
        var broken = opened.getFirst();
        var thrown = catchThrowable(() -> recorder.record("k", LOANS));
        assertThat(thrown).isInstanceOfSatisfying(Refused.class, refused -> assertThat(refused.code()).isEqualTo(Code.NOT_RECORDED));
        assertThat(thrown.getCause()).as("for the trace").isNotNull();
        await().atMost(Duration.ofSeconds(5)).until(() -> producers.open() == 1);
        assertThat(broken.closed()).isTrue();
        assertThat(opened).hasSize(2);
    }

    private Recorder recorder(Supplier<MockProducer<String, String>> kafka) {
        var outage = new OutageLog(NOPLogger.NOP_LOGGER, "Kafka");
        producers = new Producers(name -> {
            var producer = kafka.get();
            producer.initTransactions();
            opened.add(producer);
            return producer;
        }, List.of("n-0"), outage);
        producers.openAll();
        await().atMost(Duration.ofSeconds(5)).until(() -> producers.open() == 1);
        var properties = new IngestProperties(0, 1, Duration.ofMillis(300), Duration.ofMillis(200),
                new IngestProperties.Topics("loans", true, 4, (short) 1, Duration.ofDays(14)), 500, Duration.ofDays(7), Duration.ofMinutes(1), null);
        return new Recorder(producers, new Broker(null, producers, outage), properties, JsonMapper.builder().build(), Tracer.NOOP);
    }

    private static MockProducer<String, String> kafka() {
        return new MockProducer<>(true, null, new StringSerializer(), new StringSerializer());
    }

    private static LoanEvent loan(String titleId) {
        return new LoanEvent(titleId, "2026-12-30T13:58:20.000Z", "2026-12-30T14:00:00.021Z");
    }
}
