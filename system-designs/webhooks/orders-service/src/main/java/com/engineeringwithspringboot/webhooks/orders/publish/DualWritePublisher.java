package com.engineeringwithspringboot.webhooks.orders.publish;

import com.engineeringwithspringboot.webhooks.orders.OrderEvent;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * ❌ Episode 2. Commit the order, then send the event to Kafka. Two writes to two systems with nothing tying them
 * together: if the process dies between them, the order exists and its event never will.
 */
@Component
@ConditionalOnProperty(name = "orders.publish", havingValue = "dual-write")
class DualWritePublisher implements EventPublisher {

    private final KafkaTemplate<String, String> kafka;
    private final OrderTopics topics;

    DualWritePublisher(KafkaTemplate<String, String> kafka, OrderTopics topics) {
        this.kafka = kafka;
        this.topics = topics;
    }

    @Override
    public void inTransaction(OrderEvent event, String payload) {
        // nothing: the event is sent after the commit
    }

    @Override
    public void afterCommit(OrderEvent event, String payload) {
        try {
            kafka.send(topics.events(), event.data().orderId().toString(), payload).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("order committed, event not sent: " + event.id(), e);
        }
    }
}
