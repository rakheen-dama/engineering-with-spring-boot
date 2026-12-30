package com.engineeringwithspringboot.showcase.uber.location.events;

import com.engineeringwithspringboot.showcase.uber.location.drivers.Drivers;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Keeps the copy of who is on a ride. One thread for each partition: while one waits for its Redis, the others go on. */
@Component
class DriverListener {

    private final Drivers drivers;
    private final JsonMapper json;

    DriverListener(Drivers drivers, JsonMapper json) {
        this.drivers = drivers;
        this.json = json;
    }

    @KafkaListener(id = "drivers", idIsGroup = false, topics = "${location.topics.drivers}", concurrency = "${location.topics.partitions}")
    void on(ConsumerRecord<String, String> record) {
        var event = DriverEvent.read(json, record.value());
        drivers.onRide(event.driverId(), event.busy(), event.version());
    }
}
