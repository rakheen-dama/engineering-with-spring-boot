package com.engineeringwithspringboot.showcase.topk.loaningest.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.OutageLog;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.KafkaException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** What the log says of an outage, with Kafka played by the test. */
@ExtendWith(OutputCaptureExtension.class)
class BrokerTest {

    /**
     * Only one of two producers broke. Kafka answers again while the try to open that one, begun before, is still under way and then
     * fails: this is the end of the same outage, not another one.
     */
    @Test
    void anOutageIsOneLineWhenItBeginsAndOneWhenItIsOver(CapturedOutput output) throws Exception {
        var away = new AtomicBoolean();
        var trying = new CountDownLatch(1);
        var tooLate = new CountDownLatch(1);
        var outage = new OutageLog(LoggerFactory.getLogger(BrokerTest.class), "Kafka");
        var producers = new Producers(name -> {
            if (away.get()) {
                trying.countDown();
                wait(tooLate);
                throw new KafkaException("timed out");
            }
            return new MockProducer<>();
        }, List.of("n-0", "n-1"), outage);
        var topic = mock(Topic.class);
        var broker = new Broker(topic, producers, outage);
        try {
            broker.look();
            await().atMost(Duration.ofSeconds(5)).until(() -> producers.open() == 2);

            away.set(true);
            producers.broken(producers.take(Duration.ofSeconds(1)));
            wait(trying);
            doThrow(new KafkaException("gone")).when(topic).answers();
            broker.look();

            doNothing().when(topic).answers();
            broker.look();
            away.set(false);
            tooLate.countDown();
            await().atMost(Duration.ofSeconds(5)).until(() -> producers.open() == 2);
            broker.look();
        } finally {
            tooLate.countDown();
            producers.stop();
        }
        assertThat(output.getAll().lines().filter(line -> line.contains("Kafka is"))).satisfiesExactly(
                line -> assertThat(line).contains("Kafka isn't answering", "gone"),
                line -> assertThat(line).contains("Kafka is back"));
    }

    private static void wait(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
