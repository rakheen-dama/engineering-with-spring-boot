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
 * Sends without waiting, lets the producer gather records per partition for up to 20 ms or 256 KB, and
 * compresses each batch with zstd. One request carries a batch per partition; the broker stores the
 * batch as it arrived (still compressed) and replicates it in one piece. Then {@code flush()} waits for
 * all acknowledgements at once.
 */
@Component("batched")
class Batched implements BulkImporter {

    private final String bootstrapServers;

    Batched(@Value("${spring.kafka.bootstrap-servers}") String bootstrapServers) {
        this.bootstrapServers = bootstrapServers;
    }

    @Override
    public ImportReport importAll(String topic, List<ParcelScan> scans) {
        try (var producer = Producers.create(bootstrapServers, Map.of(
                ProducerConfig.LINGER_MS_CONFIG, 20,
                ProducerConfig.BATCH_SIZE_CONFIG, 256 * 1024,
                ProducerConfig.COMPRESSION_TYPE_CONFIG, "zstd"))) {
            for (var scan : scans) {
                producer.send(new ProducerRecord<>(topic, scan.parcelId(), scan.toJson()));
            }
            producer.flush();
            return new ImportReport(scans.size(), ProducerMetrics.requests(producer));
        }
    }
}
