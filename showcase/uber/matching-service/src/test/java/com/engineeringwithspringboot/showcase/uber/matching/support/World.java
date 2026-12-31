package com.engineeringwithspringboot.showcase.uber.matching.support;

import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.matching.support.PushStub.Phone;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/** Everything around matching-service: the three it calls as stubs, a real Kafka and a real Temporal. Topics and task queue are its own. */
public final class World implements AutoCloseable {

    static final String TOKEN_RIDE = "test-token-matching-to-ride";
    static final String TOKEN_LOCATION = "test-token-matching-to-location";
    static final String TOKEN_CITY = "test-token-matching-to-city";
    private static final AtomicInteger AREAS = new AtomicInteger(1);

    private final String name = "w-" + UUID.randomUUID();
    private final String temporal;
    public final RideStub rides = new RideStub(this::tell);
    public final LocationStub location = new LocationStub();
    public final PushStub push = new PushStub(rides);

    public World() {
        this(Temporal.shared().address());
    }

    public World(String temporalAddress) {
        this.temporal = temporalAddress;
    }

    /** What the service needs to know of it. */
    public Map<String, String> settings() {
        var settings = new TreeMap<String, String>();
        settings.put("TEMPORAL_ADDRESS", temporal);
        settings.put("KAFKA_BOOTSTRAP_SERVERS", Kafka.shared().address());
        settings.put("RIDE_URL", rides.url());
        settings.put("LOCATION_URL", location.url());
        settings.put("CITY_URL", push.url());
        settings.put("MATCHING_TO_RIDE_TOKEN", TOKEN_RIDE);
        settings.put("MATCHING_TO_LOCATION_TOKEN", TOKEN_LOCATION);
        settings.put("MATCHING_TO_CITY_TOKEN", TOKEN_CITY);
        settings.put("matching.topics.requests", name + "-requests");
        settings.put("matching.topics.updates", name + "-updates");
        settings.put("spring.kafka.consumer.group-id", name);
        settings.put("matching.temporal.task-queue", name);
        return settings;
    }

    /** A part of the world of a test's own. */
    public static int area() {
        return AREAS.getAndIncrement();
    }

    public void driver(String driver, int area, int metres, Phone phone) {
        push.phone(driver, phone);
        location.put(driver, area, metres);
    }

    public UUID request(int area) {
        return request(area, Duration.ofMinutes(1));
    }

    public UUID request(int area, Duration within) {
        var rideId = UUID.randomUUID();
        var matchBy = Instant.now().plus(within);
        rides.requested(rideId, matchBy);
        requestEvent(rideId, area, matchBy);
        return rideId;
    }

    public void requestEvent(UUID rideId, int area, Instant matchBy) {
        Kafka.shared().send(name + "-requests", rideId.toString(), "{\"rideId\":\"%s\",\"lat\":%d,\"lng\":28.0473,\"matchBy\":\"%s\",\"addedLater\":1}"
                .formatted(rideId, area, matchBy));
    }

    public void event(String topic, String key, String value) {
        Kafka.shared().send(name + "-" + topic, key, value);
    }

    private void tell(String type, UUID rideId, UUID offerId, String driverId) {
        Thread.ofVirtual().start(() -> event("updates", rideId.toString(), "{\"type\":\"%s\",\"rideId\":\"%s\",\"offerId\":%s,\"driverId\":%s}"
                .formatted(type, rideId, quoted(offerId), quoted(driverId))));
    }

    private static String quoted(Object value) {
        return value == null ? null : "\"" + value + "\"";
    }

    public void awaitStarted() {
        Kafka.shared().awaitApplied(name + "-requests", name);
    }

    public void awaitStatus(UUID ride, String status, int seconds) {
        await(status + " for " + ride).atMost(Duration.ofSeconds(seconds)).pollInterval(Duration.ofMillis(50))
                .until(() -> rides.status(ride).equals(status));
    }

    public void awaitAsked(UUID ride, String driver, int seconds) {
        await(driver + " is asked").atMost(Duration.ofSeconds(seconds)).pollInterval(Duration.ofMillis(20))
                .until(() -> rides.asked(ride).contains(driver));
    }

    /** Whom it asked at the same time as somebody else: nobody, ever. */
    public static List<RideStub.Offer> overlapping(List<RideStub.Offer> offers) {
        return offers.stream().filter(a -> offers.stream().anyMatch(b -> a != b && !a.offeredAt().isAfter(b.offeredAt())
                && a.end().isAfter(b.offeredAt()))).toList();
    }

    @Override
    public void close() {
        push.close();
        location.close();
        rides.close();
    }
}
