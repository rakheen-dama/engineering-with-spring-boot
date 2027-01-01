package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.DescribeTopicsOptions;
import org.apache.kafka.clients.admin.ListOffsetsOptions;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.common.IsolationLevel;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.ApiException;
import org.apache.kafka.common.errors.RetriableException;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.stereotype.Component;

/** What Kafka says about the topic {@code loans}. Every question takes 1 s at most and throws {@link KafkaAway} without an answer. */
@Component
public class LoansTopic implements DisposableBean {

    static final Duration PATIENCE = Duration.ofSeconds(1);
    /** After so many questions in a row without an answer, the next one goes through a new client. */
    private static final int ENOUGH = 10;

    /** Kafka didn't answer, or not in time. */
    public static final class KafkaAway extends RuntimeException {
        KafkaAway(Throwable cause) {
            super(cause);
        }
    }

    private final String name;
    private final Map<String, Object> settings;
    private Admin admin;
    private int unanswered;

    public LoansTopic(CounterProperties properties, KafkaAdmin kafka) {
        this.name = properties.topics().loans();
        this.settings = kafka.getConfigurationProperties();
    }

    /**
     * Where partitions end. {@code READ_UNCOMMITTED}: with every record, also those of transactions that are still open.
     * {@code READ_COMMITTED}: before the first open transaction, as far as anybody can read.
     */
    public Map<Integer, Long> ends(Collection<Integer> partitions, IsolationLevel level) {
        return offsets(partitions, OffsetSpec.latest(), level);
    }

    Map<Integer, Long> earliest(Collection<Integer> partitions) {
        return offsets(partitions, OffsetSpec.earliest(), IsolationLevel.READ_UNCOMMITTED);
    }

    private Map<Integer, Long> offsets(Collection<Integer> partitions, OffsetSpec spec, IsolationLevel level) {
        var asked = new HashMap<TopicPartition, OffsetSpec>();
        partitions.forEach(partition -> asked.put(new TopicPartition(name, partition), spec));
        var answer = ask(admin -> admin.listOffsets(asked, new ListOffsetsOptions(level).timeoutMs((int) PATIENCE.toMillis())).all());
        var offsets = new HashMap<Integer, Long>();
        answer.forEach((partition, info) -> offsets.put(partition.partition(), info.offset()));
        return offsets;
    }

    /** @param id changes if the topic is deleted and made again */
    record Description(String id, int partitions) {
    }

    Description describe() {
        var topic = ask(admin -> admin.describeTopics(List.of(name), new DescribeTopicsOptions().timeoutMs((int) PATIENCE.toMillis()))
                .allTopicNames()).get(name);
        return new Description(topic.topicId().toString(), topic.partitions().size());
    }

    /**
     * A client whose own thread has ended (an Error does that) says the same as one whose Kafka is away, for ever. So after a
     * while a new one is made, whatever the reason.
     */
    <T> T ask(Function<Admin, KafkaFuture<T>> question) {
        var asked = admin();
        try {
            var answer = answer(question.apply(asked));
            answered();
            return answer;
        } catch (KafkaAway e) {
            if (e.getCause() instanceof ApiException && !(e.getCause() instanceof RetriableException)) {
                answered();                                        // "no" is an answer
            } else {
                notAnswered(asked);
            }
            throw e;
        } catch (KafkaException | IllegalStateException e) {       // a closed client doesn't even take the question
            notAnswered(asked);
            throw new KafkaAway(e);
        }
    }

    private synchronized void answered() {
        unanswered = 0;
    }

    private void notAnswered(Admin asked) {
        synchronized (this) {
            if (asked != admin || ++unanswered < ENOUGH) {
                return;
            }
            admin = null;
            unanswered = 0;
        }
        asked.close(Duration.ZERO);
    }

    private static <T> T answer(KafkaFuture<T> future) {
        try {
            return future.get(PATIENCE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw new KafkaAway(e.getCause());
        } catch (TimeoutException e) {
            throw new KafkaAway(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KafkaAway(e);
        }
    }

    /** Made when it is needed: while Kafka's name can't be looked up there is none. */
    synchronized Admin admin() {
        if (admin == null) {
            try {
                admin = Admin.create(settings);
            } catch (RuntimeException e) {
                throw new KafkaAway(e);
            }
        }
        return admin;
    }

    @Override
    public synchronized void destroy() {
        if (admin != null) {
            admin.close(PATIENCE);
        }
    }
}
