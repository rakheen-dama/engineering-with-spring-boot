package com.engineeringwithspringboot.scalingwrites.live;

import java.util.HashMap;
import java.util.UUID;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.DefaultAfterRollbackProcessor;
import org.springframework.kafka.transaction.KafkaTransactionManager;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Episode 9b: Kafka transactions for the write processors, and only for them.
 *
 * <p>The transactional producer, its template and its transaction manager are deliberately NOT
 * beans: a second {@code KafkaTemplate} would make Spring Boot back off its own, and a
 * {@code KafkaTransactionManager} bean would make every other listener (and Boot's
 * {@code TransactionTemplate}) transactional too. Only the container factory below is a bean,
 * because {@code @KafkaListener(containerFactory = ...)} looks it up by name.
 */
@Configuration(proxyBeanMethods = false)
class ExactlyOnceKafka implements DisposableBean {

    private final DefaultKafkaProducerFactory<String, String> producers;
    private final KafkaTemplate<String, String> template;
    private final KafkaTransactionManager<String, String> transactions;

    ExactlyOnceKafka(ProducerFactory<String, String> bootProducers) {
        // Boot's producer settings (servers, serializers) plus a transactional.id prefix, unique
        // per instance: Kafka fences a "zombie" that still uses the same transactional id.
        this.producers = new DefaultKafkaProducerFactory<>(new HashMap<>(bootProducers.getConfigurationProperties()));
        this.producers.setTransactionIdPrefix("live-write-processor-" + UUID.randomUUID() + "-");
        this.template = new KafkaTemplate<>(producers);
        this.transactions = new KafkaTransactionManager<>(producers);
    }

    /** Sends inside the listener's Kafka transaction. */
    KafkaTemplate<String, String> template() {
        return template;
    }

    /**
     * Each batch runs in a Kafka transaction: what the listener sends, plus the consumer offsets
     * of the batch, commit together or not at all. A failed batch is rolled back and delivered
     * again, forever (an acknowledged like is never skipped).
     */
    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String> exactlyOnceListenerFactory(
            @Qualifier("kafkaConsumerFactory") ConsumerFactory<String, String> consumers) {
        var factory = new ConcurrentKafkaListenerContainerFactory<String, String>();
        factory.setConsumerFactory(consumers);
        factory.setBatchListener(true);
        factory.getContainerProperties().setKafkaAwareTransactionManager(transactions);
        factory.setAfterRollbackProcessor(new DefaultAfterRollbackProcessor<>(new FixedBackOff(100, FixedBackOff.UNLIMITED_ATTEMPTS)));
        return factory;
    }

    @Override
    public void destroy() {
        producers.destroy();
    }
}
