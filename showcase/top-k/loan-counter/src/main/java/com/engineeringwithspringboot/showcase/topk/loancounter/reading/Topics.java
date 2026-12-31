package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.admin.CreateTopicsOptions;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.apache.kafka.common.errors.TopicExistsException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Declares the two topics (contracts/events.md). One that is there is left as it is. */
@Component
class Topics {

    private static final Logger log = LoggerFactory.getLogger(Topics.class);

    private final LoansTopic loans;
    private final CounterProperties.Topics topics;

    Topics(LoansTopic loans, CounterProperties properties) {
        this.loans = loans;
        this.topics = properties.topics();
    }

    /** Called from the reading thread, before it looks where to go on: so again and again until Kafka answers. */
    void declare() {
        if (!topics.create()) {
            return;
        }
        var declared = List.of(
                new NewTopic(topics.loans(), topics.partitions(), topics.replicas())
                        .configs(Map.of(TopicConfig.RETENTION_MS_CONFIG, String.valueOf(topics.retention().toMillis()))),
                new NewTopic(topics.snapshots(), 1, topics.replicas()).configs(Map.of(
                        TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_COMPACT,
                        TopicConfig.SEGMENT_BYTES_CONFIG, "16777216", TopicConfig.SEGMENT_MS_CONFIG, "60000",
                        TopicConfig.MAX_MESSAGE_BYTES_CONFIG, "1048576")));
        var made = loans.admin().createTopics(declared, new CreateTopicsOptions().timeoutMs((int) LoansTopic.PATIENCE.toMillis())).values();
        for (var topic : made.entrySet()) {
            try {
                LoansTopic.answer(topic.getValue());
                log.info("made the topic {}", topic.getKey());
            } catch (LoansTopic.KafkaAway e) {
                if (!(e.getCause() instanceof TopicExistsException)) {
                    throw e;
                }
            }
        }
    }
}
