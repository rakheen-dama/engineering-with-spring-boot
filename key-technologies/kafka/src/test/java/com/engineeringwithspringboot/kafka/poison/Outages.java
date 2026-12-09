package com.engineeringwithspringboot.kafka.poison;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import org.springframework.boot.test.context.TestComponent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Test-only {@link DeliveryHook}: the mail gateway refuses a given scan the next n times. */
@TestComponent
public class Outages implements DeliveryHook {

    public static class GatewayUnavailable extends RuntimeException {
        GatewayUnavailable(String eventId) {
            super("mail gateway unavailable for " + eventId);
        }
    }

    private final Map<String, Integer> failuresLeft = new ConcurrentHashMap<>();

    public void failNext(String eventId, int times) {
        failuresLeft.put(eventId, times);
    }

    @Override
    public void beforeSend(ParcelScan scan) {
        if (failuresLeft.computeIfPresent(scan.eventId(), (id, n) -> n - 1) instanceof Integer n && n >= 0) {
            throw new GatewayUnavailable(scan.eventId());
        }
    }
}
