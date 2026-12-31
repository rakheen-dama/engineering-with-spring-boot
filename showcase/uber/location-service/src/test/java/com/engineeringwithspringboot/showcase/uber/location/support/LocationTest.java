package com.engineeringwithspringboot.showcase.uber.location.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.location.regions.Place;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The service as it runs, with compose's three Redis servers and Kafka. Tests share them and use drivers of their own. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=location-service", "management.server.port=0", "management.tracing.export.enabled=false", "LOG_FORMAT=",
        "LOCATION_REDIS_PASSWORD=" + Redis.PASSWORD, "GATEWAY_TO_LOCATION_TOKEN=" + LocationTest.GATEWAY,
        "RIDE_TO_LOCATION_TOKEN=" + LocationTest.RIDE, "MATCHING_TO_LOCATION_TOKEN=" + LocationTest.MATCHING})
@Import(TestClock.class)
public abstract class LocationTest {

    public static final String GATEWAY = "test-token-gateway-to-location";
    public static final String RIDE = "test-token-ride-to-location";
    public static final String MATCHING = "test-token-matching-to-location";
    private static final AtomicInteger NAMES = new AtomicInteger();

    @DynamicPropertySource
    static void surroundings(DynamicPropertyRegistry registry) {
        registry.add("REDIS_NODES", () -> Redis.nodes(Redis.shared()));
        registry.add("KAFKA_BOOTSTRAP_SERVERS", () -> Kafka.shared().address());
    }

    /** What a class with Redis servers of its own calls from its own {@code @DynamicPropertySource}: its events are its own too. */
    protected static void ownTopic(DynamicPropertyRegistry registry) {
        var name = "drivers-" + UUID.randomUUID();
        registry.add("location.topics.drivers", () -> name);
        registry.add("spring.kafka.consumer.group-id", () -> name);
    }

    @LocalServerPort
    protected int port;
    @LocalManagementPort
    protected int managementPort;
    @Value("${location.topics.drivers}")
    protected String topic;
    @Value("${spring.kafka.consumer.group-id}")
    protected String group;
    @Autowired
    protected TestClock clock;
    protected Api api;

    @BeforeEach
    void connect() {
        api = new Api(port);
    }

    protected List<Redis> redis() {
        return Redis.shared();
    }

    /** Somebody nobody else in these tests knows. */
    protected static String somebody(String name) {
        return name + "-" + NAMES.incrementAndGet();
    }

    /** A place far away from every other test's. */
    protected static Place somewhere() {
        int n = NAMES.incrementAndGet();
        return new Place(-50 + n / 60 * 1.5, -120 + n % 60 * 3);
    }

    protected static String session() {
        return UUID.randomUUID().toString();
    }

    protected Api.Reply ping(String driver, String session, long seq, Place at) {
        return api.post(driver, "/api/driver/position",
                "{\"session\":\"%s\",\"seq\":%d,\"lat\":%s,\"lng\":%s}".formatted(session, seq, at.lat(), at.lng()));
    }

    /** On duty at this place, in a session of its own; returns it. */
    protected String onDuty(String driver, Place at) {
        var session = session();
        assertThat(ping(driver, session, 1, at).status()).isEqualTo(204);
        return session;
    }

    protected Api.Reply offDuty(String driver, String session) {
        return api.post(driver, "/api/driver/off-duty", "{\"session\":\"" + session + "\"}");
    }

    protected Api.Reply search(Place at, int radius, int limit) {
        return api.send("GET", MATCHING, null, "/internal/drivers/nearby?lat=%s&lng=%s&radiusMetres=%d&limit=%d"
                .formatted(at.lat(), at.lng(), radius, limit), null);
    }

    /** Whom a search finds within 3 km, the nearest first. */
    protected List<String> near(Place at) {
        return near(at, 3_000, 1_000);
    }

    protected List<String> near(Place at, int radius, int limit) {
        var reply = search(at, radius, limit);
        assertThat(reply.status()).as("%s", reply.body()).isEqualTo(200);
        return reply.body().required("drivers").valueStream().map(d -> d.required("driverId").asString()).toList();
    }

    protected Api.Reply position(String driver) {
        return api.send("GET", RIDE, null, "/internal/drivers/" + driver + "/position", null);
    }

    /** As ride-service says it. */
    protected void onRide(String driver, boolean busy, long version) {
        Kafka.shared().send(topic, driver, "{\"driverId\":\"%s\",\"busy\":%s,\"version\":%d,\"addedLater\":1}".formatted(driver, busy, version));
    }

    protected void awaitApplied() {
        Kafka.shared().awaitApplied(topic, group);
    }

    protected boolean alive() {
        return new Api(managementPort).get(null, "/actuator/health/liveness").status() == 200;
    }

    protected boolean ready() {
        return new Api(managementPort).get(null, "/actuator/health/readiness").status() == 200;
    }

    protected static void isProblem(Api.Reply reply, int status, String code) {
        assertThat(reply.status()).as("%s", reply.body()).isEqualTo(status);
        assertThat(reply.code()).isEqualTo(code);
        assertThat(reply.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(reply.headers().firstValue("Retry-After").orElse(null)).isEqualTo(status == 503 ? "1" : null);
    }
}
