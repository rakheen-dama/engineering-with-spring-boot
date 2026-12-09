package com.engineeringwithspringboot.kafka.keys;

import com.engineeringwithspringboot.kafka.Topics;
import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import com.engineeringwithspringboot.kafka.parcels.Status;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

import static com.engineeringwithspringboot.kafka.web.Strategies.pick;

@RestController
class ScanController {

    record Scan(String parcelId, String merchantId, Status status) {
    }

    record Stored(int partition, long offset) {
    }

    private final Map<String, ScanPublisher> strategies;
    private final TrackingView view;
    private final Topics topics;

    ScanController(Map<String, ScanPublisher> strategies, TrackingView view, Topics topics) {
        this.strategies = strategies;
        this.view = view;
        this.topics = topics;
    }

    /** Waits for Kafka's acknowledgement and answers with where the scan was stored. */
    @PostMapping("/scans")
    Stored scan(@RequestParam String strategy, @RequestBody Scan scan) throws Exception {
        // Every field decides something: the key (parcel or merchant) and the tracking view's status.
        if (isBlank(scan.parcelId()) || isBlank(scan.merchantId()) || scan.status() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "parcelId, merchantId and status are required");
        }
        var meta = pick(strategies, strategy)
                .publish(ScanTopic.NAME, ParcelScan.of(scan.parcelId(), scan.merchantId(), scan.status()))
                .get();
        return new Stored(meta.partition(), meta.offset());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    @GetMapping("/parcels/{parcelId}")
    ResponseEntity<TrackingView.Tracked> parcel(@PathVariable String parcelId) {
        return ResponseEntity.of(view.find(parcelId));
    }

    /** Records per partition of the scan topic (its end offsets): the skew k6 reports. */
    @GetMapping("/scans/partitions")
    Map<Integer, Long> partitions() {
        return topics.endOffsets(ScanTopic.NAME);
    }
}
