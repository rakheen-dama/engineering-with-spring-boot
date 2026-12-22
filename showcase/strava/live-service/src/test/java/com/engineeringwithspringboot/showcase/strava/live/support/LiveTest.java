package com.engineeringwithspringboot.showcase.strava.live.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/** The service as it runs, with compose's Redis and Kafka. Tests share them and use athletes of their own. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=live-service", "management.server.port=0", "management.tracing.export.enabled=false", "LOG_FORMAT=",
        "REDIS_HOST=127.0.0.1", "LIVE_REDIS_PASSWORD=" + Redis.PASSWORD, "GATEWAY_TO_LIVE_TOKEN=" + LiveTest.GATEWAY})
public abstract class LiveTest {

    public static final String GATEWAY = "test-token-gateway-to-live";
    private static final AtomicLong VERSIONS = new AtomicLong();
    private static final AtomicLong NAMES = new AtomicLong();

    @DynamicPropertySource
    static void surroundings(DynamicPropertyRegistry registry) {
        registry.add("REDIS_PORT", () -> Redis.shared().port());
        registry.add("KAFKA_BOOTSTRAP_SERVERS", () -> Kafka.shared().address());
    }

    /** What a class with a Redis or a Kafka of its own calls from its own {@code @DynamicPropertySource}. */
    protected static void ownTopic(DynamicPropertyRegistry registry) {
        var name = "friendships-" + UUID.randomUUID();
        registry.add("live.topics.friendships", () -> name);
        registry.add("spring.kafka.consumer.group-id", () -> name);
    }

    @LocalServerPort
    protected int port;
    @LocalManagementPort
    protected int managementPort;
    @Value("${live.topics.friendships}")
    protected String topic;
    @Value("${spring.kafka.consumer.group-id}")
    protected String group;
    protected Api api;

    @BeforeEach
    void connect() {
        api = new Api(port);
    }

    protected Kafka kafka() {
        return Kafka.shared();
    }

    protected Redis redis() {
        return Redis.shared();
    }

    /** Somebody nobody else in these tests knows. */
    protected static String somebody(String name) {
        return name + "-" + NAMES.incrementAndGet();
    }

    protected static UUID newActivity() {
        return activityAt(Instant.now());
    }

    protected static UUID activityAt(Instant start) {
        var random = ThreadLocalRandom.current();
        return new UUID(start.toEpochMilli() << 16 | 0x7000 | random.nextInt(0x1000), random.nextLong() >>> 2 | 1L << 63);
    }

    /** An event with the next version; returns the version. */
    protected long says(String athlete, String friend, boolean accepted) {
        long version = VERSIONS.incrementAndGet();
        says(athlete, friend, accepted, version);
        return version;
    }

    protected void says(String athlete, String friend, boolean accepted, long version) {
        kafka().send(topic, athlete + "|" + friend, ("{\"athleteId\":\"%s\",\"friendId\":\"%s\",\"accepted\":%s,\"version\":%d,"
                + "\"addedLater\":true}").formatted(athlete, friend, accepted, version));
    }

    protected void friends(String one, String other) {
        says(one, other, true);
        says(other, one, true);
    }

    protected void awaitApplied() {
        kafka().awaitApplied(topic, group);
    }

    protected void awaitCopied() {
        await("the copy is whole").atMost(Duration.ofSeconds(40)).pollInterval(Duration.ofMillis(50)).ignoreExceptions()
                .until(() -> redis().commands().exists("live:friends-copied") == 1 && ready());
    }

    protected boolean ready() {
        return new Api(managementPort).get(null, "/actuator/health/readiness").status() == 200;
    }

    /** An update with the points {@code from} to {@code to - 1}. */
    protected static String update(UUID activity, String state, int metres, int from, int to) {
        var seq = new ArrayList<String>();
        var lat = new ArrayList<String>();
        var lon = new ArrayList<String>();
        var at = new ArrayList<String>();
        for (int i = from; i < to; i++) {
            seq.add(Integer.toString(i));
            lat.add(Double.toString(60 + i * 0.0001));
            lon.add("10.5");
            at.add(Long.toString((activity.getMostSignificantBits() >>> 16) + i * 2_000L));
        }
        return "{\"activityId\":\"%s\",\"type\":\"RIDE\",\"state\":\"%s\",\"distanceMeters\":%d,\"movingSeconds\":%d,\"points\":{\"seq\":%s,\"lat\":%s,\"lon\":%s,\"at\":%s}}"
                .formatted(activity, state, metres, metres / 8, seq, lat, lon, at);
    }

    protected Api.Reply share(String athlete, String update) {
        return api.post(athlete, "/api/athletes/" + athlete + "/live", update);
    }

    protected Api.Reply poll(String viewer, String athlete, JsonNode last) {
        return api.get(viewer, "/api/athletes/" + athlete + "/live" + (last == null ? ""
                : "?activity=" + last.required("activityId").asString() + "&since=" + last.required("next").asLong()));
    }

    protected static List<Integer> seqs(Api.Reply reply) {
        return reply.body().required("points").required("seq").valueStream().map(JsonNode::asInt).toList();
    }

    protected static void isProblem(Api.Reply reply, int status, String code) {
        assertThat(reply.status()).as("%s", reply.body()).isEqualTo(status);
        assertThat(reply.code()).isEqualTo(code);
        assertThat(reply.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(reply.headers().firstValue("Retry-After").orElse(null))
                .isEqualTo(status != 503 ? null : code.equals("being-rebuilt") ? "2" : "1");
    }
}
