package com.engineeringwithspringboot.kafka.batching;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import com.engineeringwithspringboot.kafka.parcels.Status;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.engineeringwithspringboot.kafka.web.Strategies.pick;

@RestController
class ImportController {

    private final Map<String, BulkImporter> strategies;

    ImportController(Map<String, BulkImporter> strategies) {
        this.strategies = strategies;
    }

    /** Imports {@code count} generated scans into {@code parcel-scans}. */
    @PostMapping("/imports")
    BulkImporter.ImportReport importScans(@RequestParam String strategy, @RequestParam(defaultValue = "1000") int count)
            throws Exception {
        String batch = UUID.randomUUID().toString().substring(0, 8);
        var scans = IntStream.range(0, count)
                .mapToObj(i -> ParcelScan.of("parcel-" + batch + "-" + i, "shop-" + i % 50, Status.IN_TRANSIT))
                .toList();
        return pick(strategies, strategy).importAll("parcel-scans", scans);
    }
}
