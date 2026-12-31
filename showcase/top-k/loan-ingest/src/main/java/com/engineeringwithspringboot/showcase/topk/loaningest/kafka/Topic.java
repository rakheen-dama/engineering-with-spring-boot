package com.engineeringwithspringboot.showcase.topk.loaningest.kafka;

import com.engineeringwithspringboot.showcase.topk.loaningest.IngestProperties;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.CreateTopicsOptions;
import org.apache.kafka.clients.admin.DescribeTopicsOptions;
import org.apache.kafka.clients.admin.ListOffsetsOptions;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.TopicConfig;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.stereotype.Component;

/**
 * The topic of loans. loan-counter declares it too, with the same settings: whoever comes first. One that is there already is
 * left as it is, whatever its settings (contracts/events.md). Used by one thread.
 */
@Component
class Topic implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(Topic.class);
    private static final int AT_MOST = 1_000;                 // ms, for each question
    private static final int TRIES = 20;                      // a topic that has just been made isn't known at once
    private static final Duration PAUSE = Duration.ofMillis(50);

    private final Map<String, Object> settings;
    private final IngestProperties.Topics topics;
    private Admin admin;
    private boolean oddPartitionsNoticed;

    Topic(KafkaAdmin kafka, IngestProperties properties) {
        this.settings = kafka.getConfigurationProperties();
        this.topics = properties.topics();
    }

    /** Returns if every partition has a leader that answers. If the topic isn't there, it is made first. */
    void answers() throws ExecutionException, InterruptedException {
        if (admin == null) {
            admin = Admin.create(settings);                   // it throws while Kafka's name can't be looked up
        }
        var latest = new HashMap<TopicPartition, OffsetSpec>();
        found().partitions().forEach(partition -> latest.put(new TopicPartition(topics.loans(), partition.partition()), OffsetSpec.latest()));
        if (latest.size() != topics.partitions() && !oddPartitionsNoticed) {
            oddPartitionsNoticed = true;
            log.error("{} has {} partitions, not {}: loan-counter won't count these loans", topics.loans(), latest.size(), topics.partitions());
        }
        admin.listOffsets(latest, new ListOffsetsOptions().timeoutMs(AT_MOST)).all().get();
    }

    private TopicDescription found() throws ExecutionException, InterruptedException {
        try {
            return describe();
        } catch (ExecutionException e) {
            if (!(e.getCause() instanceof UnknownTopicOrPartitionException) || !topics.create()) {
                throw e;
            }
        }
        declare();
        for (int n = 1; ; n++) {
            try {
                return describe();
            } catch (ExecutionException e) {
                if (n == TRIES) {
                    throw e;
                }
                Thread.sleep(PAUSE);
            }
        }
    }

    private TopicDescription describe() throws ExecutionException, InterruptedException {
        return admin.describeTopics(List.of(topics.loans()), new DescribeTopicsOptions().timeoutMs(AT_MOST)).allTopicNames().get().get(topics.loans());
    }

    private void declare() throws ExecutionException, InterruptedException {
        var topic = new NewTopic(topics.loans(), topics.partitions(), topics.replicas())
                .configs(Map.of(TopicConfig.RETENTION_MS_CONFIG, Long.toString(topics.retention().toMillis())));
        try {
            admin.createTopics(List.of(topic), new CreateTopicsOptions().timeoutMs(AT_MOST)).all().get();
        } catch (ExecutionException e) {
            if (!(e.getCause() instanceof TopicExistsException)) {
                throw e;
            }
        }
    }

    @Override
    public void destroy() {
        if (admin != null) {
            admin.close(Duration.ZERO);
        }
    }
}
