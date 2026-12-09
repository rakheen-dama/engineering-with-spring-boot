package com.engineeringwithspringboot.kafka.batching;

import com.engineeringwithspringboot.kafka.Producers;
import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * ❌ Sends one scan and waits for its acknowledgement before sending the next ({@code send().get()} in a
 * loop), with no linger and no compression. Every record becomes its own batch and its own request: a
 * full network round trip and a replication round trip each, and batch headers on disk for every record.
 */
@Component("send-each")
class SendEach implements BulkImporter {

    private final String bootstrapServers;

    SendEach(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        this.bootstrapServers = bootstrapServers;
    }

    @Override
    public ImportReport importAll(String topic, List<ParcelScan> scans) throws Exception {
        try (var producer = Producers.create(bootstrapServers, Map.of(
                ProducerConfig.LINGER_MS_CONFIG, 0,
                ProducerConfig.COMPRESSION_TYPE_CONFIG, "none"))) {
            for (var scan : scans) {
                producer.send(new ProducerRecord<>(topic, scan.parcelId(), scan.toJson())).get();
            }
            return new ImportReport(scans.size(), ProducerMetrics.requests(producer));
        }
    }
}
