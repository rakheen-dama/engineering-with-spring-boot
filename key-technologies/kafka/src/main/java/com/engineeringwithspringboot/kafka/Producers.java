package com.engineeringwithspringboot.kafka;

import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;

import java.util.HashMap;
import java.util.Map;

/** A plain {@link KafkaProducer} with String keys and values, plus the settings an episode is about. */
public final class Producers {

    private Producers() {
    }

    public static KafkaProducer<String, String> create(String bootstrapServers, Map<String, Object> settings) {
        var props = new HashMap<String, Object>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.putAll(settings);
        return new KafkaProducer<>(props);
    }
}
