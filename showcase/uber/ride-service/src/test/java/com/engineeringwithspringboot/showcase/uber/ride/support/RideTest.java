package com.engineeringwithspringboot.showcase.uber.ride.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The service as it runs, with compose's Postgres and Kafka. Tests share them and use people and rides of their own. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=ride-service", "management.server.port=0", "management.tracing.export.enabled=false", "LOG_FORMAT=",
        "RIDE_DB_PASSWORD=" + Postgres.PASSWORD, "GATEWAY_TO_RIDE_TOKEN=" + RideTest.GATEWAY, "MATCHING_TO_RIDE_TOKEN=" + RideTest.MATCHING,
        "RIDE_TO_LOCATION_TOKEN=" + RideTest.TO_LOCATION, "RIDE_TO_CITY_TOKEN=" + RideTest.TO_CITY})
public abstract class RideTest {

    public static final String GATEWAY = "test-token-gateway-to-ride";
    public static final String MATCHING = "test-token-matching-to-ride";
    public static final String TO_LOCATION = "test-token-ride-to-location";
    public static final String TO_CITY = "test-token-ride-to-city";
    protected static final String TRIP = """
            {"pickup": {"lat": -26.2041, "lng": 28.448121}, "destination": {"lat": -26.177128, "lng": 28.488203}}""";
    protected static final String FOUND = """
            "search": {"region": "85bcc223fffffff", "shard": 1, "regionsAsked": 1, "metres": 400}""";
    private static final AtomicInteger PEOPLE = new AtomicInteger();

    @DynamicPropertySource
    static void surroundings(DynamicPropertyRegistry registry) {
        registry.add("RIDE_DB_URL", () -> Postgres.url("rides"));
        registry.add("KAFKA_BOOTSTRAP_SERVERS", () -> Kafka.shared().address());
        registry.add("LOCATION_URL", Neighbours::url);
        registry.add("CITY_URL", Neighbours::url);
    }

    @LocalServerPort
    protected int port;
    @LocalManagementPort
    protected int managementPort;
    @Autowired
    protected JdbcClient db;
    protected Api api;

    @BeforeEach
    void connect() {
        api = new Api(port);
        Neighbours.asUsual();
    }

    protected boolean alive() {
        return new Api(managementPort).get(null, "/actuator/health/liveness").status() == 200;
    }

    protected boolean ready() {
        return new Api(managementPort).get(null, "/actuator/health/readiness").status() == 200;
    }

    /** Somebody new without a car. */
    protected String rider() {
        var id = "rider-" + PEOPLE.incrementAndGet();
        api.put(id, "/api/me", "{\"name\": \"Ada\"}").ok();
        return id;
    }

    /** Somebody new with one. */
    protected String driver() {
        var id = "driver-" + PEOPLE.incrementAndGet();
        api.put(id, "/api/me", "{\"name\": \"Dee\", \"car\": \"Blue Toyota Corolla\", \"plate\": \"KRB 104\"}").ok();
        return id;
    }

    protected UUID fare(String rider) {
        return UUID.fromString(api.post(rider, "/api/fares", TRIP).ok().text("fareId"));
    }

    protected Api.Reply request(String rider, UUID fare) {
        return api.post(rider, "/api/rides", "{\"fareId\": \"" + fare + "\"}");
    }

    /** A new ride that is looking for a driver. */
    protected UUID ride(String rider) {
        return UUID.fromString(request(rider, fare(rider)).ok().text("rideId"));
    }

    /** As matching-service. */
    protected Api.Reply offer(UUID ride, UUID offer, String driver) {
        return api.internal("PUT", "/internal/rides/" + ride + "/offers/" + offer, "{\"driverId\": \"" + driver + "\", " + FOUND + "}");
    }

    protected UUID offered(UUID ride, String driver) {
        var id = UUID.randomUUID();
        offer(ride, id, driver).ok();
        return id;
    }

    protected Api.Reply withdraw(UUID ride, UUID offer) {
        return api.internal("POST", "/internal/rides/" + ride + "/offers/" + offer + "/withdraw", null);
    }

    protected Api.Reply answer(String driver, UUID offer, String answer) {
        return api.put(driver, "/api/driver/offers/" + offer, "{\"answer\": \"" + answer + "\"}");
    }

    protected Api.Reply cancel(String who, UUID ride, String seen) {
        return api.post(who, "/api/rides/" + ride + "/cancel", "{\"while\": \"" + seen + "\"}");
    }

    protected Api.Reply step(String who, UUID ride, String step) {
        return api.post(who, "/api/rides/" + ride + "/" + step, null);
    }

    /** A ride with this driver, before the pickup. */
    protected UUID matched(String rider, String driver) {
        var ride = ride(rider);
        answer(driver, offered(ride, driver), "ACCEPT").ok();
        return ride;
    }

    protected String status(UUID ride) {
        return db.sql("SELECT status FROM rides WHERE id = ?").param(ride).query(String.class).single();
    }

    /** {@code offer_id}, {@code ride_id}: what is in the driver's row, or "-". */
    protected String row(String driver) {
        return db.sql("SELECT coalesce(offer_id::text, '-') || ' ' || coalesce(ride_id::text, '-') FROM drivers WHERE driver_id = ?").param(driver)
                .query(String.class).single();
    }

    protected String outcome(UUID offer) {
        return db.sql("SELECT coalesce(outcome, 'none') FROM offers WHERE id = ?").param(offer).query(String.class).single();
    }

    protected long count(String sql, Object... parameters) {
        return db.sql(sql).params(parameters).query(Long.class).single();
    }

    /** As if this offer had been made so much earlier: it ended this many seconds ago. */
    protected void ended(UUID offer, int secondsAgo) {
        db.sql("UPDATE offers SET expires_at = this_moment() - make_interval(secs => ?), offered_at = this_moment() - make_interval(secs => ?) WHERE id = ?")
                .params(secondsAgo, secondsAgo + 10, offer).update();
        db.sql("UPDATE drivers SET offer_until = o.expires_at FROM offers o WHERE o.id = offer_id AND offer_id = ?").param(offer).update();
    }

    protected static void isProblem(Api.Reply reply, int status, String code) {
        assertThat(reply.status()).as("%s", reply.body()).isEqualTo(status);
        assertThat(reply.code()).isEqualTo(code);
        assertThat(reply.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(reply.headers().firstValue("Retry-After").orElse(null)).isEqualTo(status == 503 ? "1" : null);
    }

    /** A 400 about this field. */
    protected static void isInvalid(Api.Reply reply, String field) {
        isProblem(reply, 400, "invalid-request");
        assertThat(reply.body().required("errors").valueStream().map(e -> e.required("field").asString())).contains(field);
    }
}
