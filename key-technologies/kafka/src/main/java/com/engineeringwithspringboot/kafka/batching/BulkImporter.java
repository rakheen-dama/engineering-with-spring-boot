package com.engineeringwithspringboot.kafka.batching;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;

import java.util.List;

/** Episode 6: loads a day's scans from a depot's export file into Kafka. */
public interface BulkImporter {

    /** @return how many requests the producer sent to the brokers, as its own {@code request-total} metric reports */
    ImportReport importAll(String topic, List<ParcelScan> scans) throws Exception;

    record ImportReport(int records, long requests) {
    }
}
