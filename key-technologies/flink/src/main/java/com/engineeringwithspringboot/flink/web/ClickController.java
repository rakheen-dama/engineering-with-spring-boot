package com.engineeringwithspringboot.flink.web;

import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.clicks.ClickProducer;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

/** Clicks in (to Kafka), counts out (from Postgres, where the Flink jobs write them). */
@RestController
class ClickController {

    static final String TOPIC = "clicks";

    private final ClickProducer producer;
    private final JdbcClient jdbc;

    ClickController(ClickProducer producer, JdbcClient jdbc) {
        this.producer = producer;
        this.jdbc = jdbc;
    }

    @PostMapping("/clicks")
    Map<String, Integer> send(@RequestBody List<Click> clicks, @RequestParam(defaultValue = TOPIC) String topic) {
        var sends = clicks.stream().map(click -> producer.send(topic, click)).toList();
        producer.flush();
        for (var send : sends) {
            try {
                send.get();   // a click Kafka did not take must not be reported as sent
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            } catch (java.util.concurrent.ExecutionException e) {
                throw new IllegalStateException("Kafka did not take a click", e.getCause());
            }
        }
        return Map.of("sent", clicks.size());
    }

    @GetMapping("/counts")
    List<Map<String, Object>> counts(@RequestParam String run) {
        return jdbc.sql("""
                        select key, window_start, window_end, clicks from window_counts
                        where run_id = ? order by window_start, key""")
                .param(run).query().listOfRows();
    }
}
