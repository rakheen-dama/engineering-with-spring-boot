package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import com.engineeringwithspringboot.showcase.topk.loancounter.reading.LoansTopic;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shards;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Databases;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Kafka;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Settings;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.time.InstantSource;
import java.util.Map;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;

/** One loan-counter, as far as it publishes: with connections, a producer and a memory of its own, and no loop. */
final class Instance implements AutoCloseable {

    final Shards shards;
    final Publisher publisher;
    private final LoansTopic loans;
    private final DefaultKafkaProducerFactory<String, String> producers;

    Instance(Settings settings, InstantSource clock) {
        this(settings, clock, settings.properties().keep(), Kafka.shared().address(), null);
    }

    /** @param reader instead of the usual one; null: that one */
    Instance(Settings settings, InstantSource clock, int keep, String kafka, ShardReader reader) {
        var properties = keep(settings.properties(), keep);
        var time = new NetworkTime(properties.timeZone());
        shards = Databases.open(settings, clock);
        loans = new LoansTopic(properties, new KafkaAdmin(Map.of("bootstrap.servers", kafka)));
        producers = new DefaultKafkaProducerFactory<>(Map.of("bootstrap.servers", kafka, "acks", "all", "enable.idempotence", true,
                "max.block.ms", 1000, "request.timeout.ms", 1000, "delivery.timeout.ms", 1000, "linger.ms", 0,
                "reconnect.backoff.max.ms", 1000), new StringSerializer(), new StringSerializer());
        publisher = new Publisher(shards, reader == null ? new ShardReader(time, properties) : reader, new Sheets(time, properties), loans,
                new Snapshots(new KafkaTemplate<>(producers), properties), time, clock, properties);
    }

    static CounterProperties keep(CounterProperties p, int keep) {
        return new CounterProperties(p.database(), p.topics(), p.timeZone(), p.openingFigures(), p.sumFor(), p.publishEvery(), keep, p.oldest(),
                p.clockAllowance(), p.keepKeys(), p.keepMinutes(), p.keepHours());
    }

    @Override
    public void close() {
        producers.destroy();
        loans.destroy();
        shards.destroy();
    }
}
