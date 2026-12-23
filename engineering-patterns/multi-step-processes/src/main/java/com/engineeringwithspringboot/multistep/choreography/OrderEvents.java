package com.engineeringwithspringboot.multistep.choreography;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;
import tools.jackson.databind.json.JsonMapper;

/** The durable log every worker reads: one topic, keyed by order id so an order's events stay in order. */
@Configuration
public class OrderEvents {

    public static final String TOPIC = "order-events";

    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;

    public OrderEvents(KafkaTemplate<String, String> kafka, JsonMapper json) {
        this.kafka = kafka;
        this.json = json;
    }

    /** Publishes and waits for the broker to acknowledge. */
    public void send(OrderEvent event) {
        try {
            kafka.send(TOPIC, Long.toString(event.orderId()), json.writeValueAsString(event)).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted publishing " + event, e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("could not publish " + event, e.getCause());
        }
    }

    public OrderEvent parse(String value) {
        return json.readValue(value, OrderEvent.class);
    }

    @Bean
    NewTopic orderEventsTopic() {
        return new NewTopic(TOPIC, 6, (short) 1);
    }

    @Bean(destroyMethod = "close")
    Admin kafkaAdminClient(KafkaAdmin kafkaAdmin) {
        return Admin.create(kafkaAdmin.getConfigurationProperties());
    }

    @Bean
    TopicsReady topicsReady(Admin admin, NewTopic orderEventsTopic) {
        return new TopicsReady(admin, List.of(orderEventsTopic), Duration.ofSeconds(30));
    }

    /**
     * A listener that throws (a crash, a service that's down) doesn't commit its offset,
     * so the event is delivered again. That is what makes workers at-least-once,
     * and why they must be idempotent.
     *
     * <p>No attempt limit (as with Temporal's activities): giving up would commit the
     * offset and drop the event, and nothing else would ever move the order on.
     * The cost: an event that can never succeed blocks its partition. A production
     * system would send it to a dead-letter topic and alert someone.
     */
    @Bean
    CommonErrorHandler redeliverOnFailure() {
        var backOff = new ExponentialBackOff(200, 2);
        backOff.setMaxInterval(5_000);
        return new DefaultErrorHandler(backOff);
    }
}
