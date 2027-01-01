package com.engineeringwithspringboot.showcase.topk.loaningest.kafka;

import com.engineeringwithspringboot.showcase.topk.loaningest.IngestProperties;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.OutageLog;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.HashMap;
import java.util.stream.IntStream;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.ProducerFactory;

/**
 * The producers, with the settings of {@code spring.kafka.producer}. Not Spring's own: with a fixed range of names its factory
 * throws when none is free, and a request here waits its turn.
 */
@Configuration(proxyBeanMethods = false)
class KafkaSetup {

    @Bean
    OutageLog kafkaOutage() {
        return new OutageLog(LoggerFactory.getLogger(Broker.class), "Kafka");
    }

    @Bean
    Producers producers(ProducerFactory<?, ?> settings, IngestProperties properties, OutageLog kafkaOutage, MeterRegistry meters) {
        var names = IntStream.range(0, properties.producers())
                .mapToObj(n -> "loan-ingest-" + properties.instance() + "-" + n).toList();
        var producers = new Producers(name -> open(settings, name, properties.topics().loans()), names, kafkaOutage);
        Gauge.builder("ingest.producers.open", producers, Producers::open).description("Kafka producers that are open, free or in use").register(meters);
        return producers;
    }

    private static KafkaProducer<String, String> open(ProducerFactory<?, ?> settings, String name, String topic) {
        var own = new HashMap<>(settings.getConfigurationProperties());
        own.put(ProducerConfig.TRANSACTIONAL_ID_CONFIG, name);
        var producer = new KafkaProducer<String, String>(own);
        try {
            producer.initTransactions();
            producer.partitionsFor(topic);                    // the first request needn't ask where the partitions are
            return producer;
        } catch (RuntimeException e) {
            producer.close(Duration.ZERO);
            throw e;
        }
    }
}
