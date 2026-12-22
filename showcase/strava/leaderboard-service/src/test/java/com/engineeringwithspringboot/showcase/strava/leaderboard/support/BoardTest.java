package com.engineeringwithspringboot.showcase.strava.leaderboard.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/** The service as it runs, with compose's Postgres, Redis and Kafka. Boards are for everybody, so tests that share it use countries of their own. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=leaderboard-service", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "LEADERBOARD_DB_PASSWORD=" + Postgres.PASSWORD, "REDIS_HOST=127.0.0.1",
        "LEADERBOARD_REDIS_PASSWORD=" + Redis.PASSWORD, "GATEWAY_TO_LEADERBOARD_TOKEN=" + BoardTest.GATEWAY})
public abstract class BoardTest {

    public static final String GATEWAY = "test-token-gateway-to-leaderboard";
    private static final AtomicLong NAMES = new AtomicLong();
    private static final AtomicLong COUNTRIES = new AtomicLong();
    private static final String[] WINDOWS = {"day", "week", "month", "all-time"};

    /** An entry of a board, as the API gives it. */
    public record Place(long rank, String athlete, long metres) {
    }

    /** An activity, as activity-service would tell about it. */
    public record Activity(UUID id, String athlete, String country, String type, Instant endedAt, long metres, String state,
                           long version) {

        public Activity as(String otherType) {
            return new Activity(id, athlete, country, otherType, endedAt, metres, state, version + 1);
        }

        public Activity deleted() {
            return new Activity(id, athlete, country, type, endedAt, metres, "DELETED", version + 1);
        }

        public Activity from(String otherCountry) {
            return new Activity(id, athlete, otherCountry, type, endedAt, metres, state, version);
        }

        public String json() {
            return ("{\"activityId\":\"%s\",\"athleteId\":\"%s\",\"country\":\"%s\",\"type\":\"%s\",\"state\":\"%s\",\"endedAt\":\"%s\","
                    + "\"distanceMeters\":%d,\"version\":%d,\"addedLater\":true}").formatted(id, athlete, country, type, state, endedAt,
                    metres, version);
        }
    }

    @DynamicPropertySource
    static void surroundings(DynamicPropertyRegistry registry) {
        registry.add("LEADERBOARD_DB_URL", () -> Postgres.url("leaderboard"));
        registry.add("REDIS_PORT", () -> Redis.shared().port());
        registry.add("KAFKA_BOOTSTRAP_SERVERS", () -> Kafka.shared().address());
    }

    /**
     * What a class with a Redis of its own calls from its own {@code @DynamicPropertySource}. Returns its database's name. It
     * sets the properties, not the variables that this class sets: which of two values for one name wins isn't defined.
     */
    protected static String own(DynamicPropertyRegistry registry, java.util.function.Supplier<Object> redisPort) {
        var name = "activities-" + UUID.randomUUID();
        var database = Postgres.another();
        registry.add("leaderboard.redis.port", redisPort);
        registry.add("spring.datasource.url", () -> Postgres.url(database));
        registry.add("leaderboard.topics.activities", () -> name);
        registry.add("spring.kafka.consumer.group-id", () -> name);
        return database;
    }

    @LocalServerPort
    protected int port;
    @LocalManagementPort
    protected int managementPort;
    @Value("${leaderboard.topics.activities}")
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

    protected String database() {
        return "leaderboard";
    }

    protected static String somebody(String name) {
        return name + "-" + NAMES.incrementAndGet();
    }

    /** One that no other test uses. */
    protected static String country() {
        long n = COUNTRIES.getAndIncrement();
        return "" + (char) ('A' + n / 26) + (char) ('A' + n % 26);
    }

    protected static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    /** Ended at one minute past midnight UTC, so many days ago. */
    protected static Activity activity(String athlete, String country, String type, int daysAgo, long metres) {
        return new Activity(UUID.randomUUID(), athlete, country, type,
                today().minusDays(daysAgo).atTime(0, 1).toInstant(ZoneOffset.UTC), metres, "COMPLETE", 1);
    }

    protected Activity send(Activity activity, Header... headers) {
        kafka().send(topic, activity.athlete(), activity.json(), headers);
        return activity;
    }

    protected void awaitApplied() {
        kafka().awaitApplied(topic, group);
    }

    protected void awaitBuilt() {
        await("the boards are whole").atMost(Duration.ofSeconds(40)).pollInterval(Duration.ofMillis(50)).ignoreExceptions()
                .until(() -> redis().commands().exists("board:built") == 1 && ready());
    }

    protected boolean ready() {
        return new Api(managementPort).get(null, "/actuator/health/readiness").status() == 200;
    }

    protected Api.Reply board(String athlete, String type, String region, String window, int limit) {
        return api.get(athlete, "/api/leaderboards/" + type + "?region=" + region + "&window=" + window + "&limit=" + limit);
    }

    protected static List<Place> places(Api.Reply reply) {
        assertThat(reply.status()).as("%s", reply.body()).isEqualTo(200);
        return reply.body().required("entries").valueStream().map(BoardTest::place).toList();
    }

    protected static Place place(JsonNode entry) {
        return entry.isNull() ? null : new Place(entry.required("rank").asLong(), entry.required("athleteId").asString(),
                entry.required("metres").asLong());
    }

    /** What a board must be: the sums in Postgres. */
    protected List<Place> truth(String type, String region, String window) {
        var from = switch (window) {
            case "day" -> today();
            case "week" -> today().minusDays(6);
            case "month" -> today().minusDays(29);
            default -> LocalDate.EPOCH;
        };
        var to = window.equals("all-time") ? today().plusDays(10) : today();
        var places = new ArrayList<Place>();
        try (var db = Postgres.connect(database()); var query = db.prepareStatement("""
                SELECT athlete_id, sum(metres) FROM efforts
                WHERE counts AND type = ? AND (? = 'world' OR country = ?) AND day BETWEEN ? AND ?
                GROUP BY athlete_id HAVING sum(metres) > 0
                ORDER BY sum(metres) DESC, athlete_id COLLATE "C" DESC LIMIT 100""")) {
            query.setString(1, type);
            query.setString(2, region);
            query.setString(3, region);
            query.setObject(4, from);
            query.setObject(5, to);
            var rows = query.executeQuery();
            while (rows.next()) {
                places.add(new Place(places.size() + 1, rows.getString(1), rows.getLong(2)));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return places;
    }

    /** Every board of these regions is the sum in Postgres. Merged ones may be 5 s old, so they are made anew first. */
    protected void boardsAreTrue(String... regions) {
        for (var region : regions) {
            for (var type : new String[] {"RUN", "RIDE"}) {
                forgetMerged(type, region);
                for (var window : WINDOWS) {
                    assertThat(places(board("nobody", type, region, window, 100))).as("%s, %s, %s", type, region, window)
                            .isEqualTo(truth(type, region, window));
                }
            }
        }
    }

    protected void forgetMerged(String type, String region) {
        redis().commands().del("board:merged:" + type + ":" + region + ":" + today() + ":7",
                "board:merged:" + type + ":" + region + ":" + today() + ":30");
    }

    /** Metres of an athlete on an all-time board; 0 if they aren't on it. */
    protected long metres(String type, String region, String athlete) {
        var reply = board(athlete, type, region, "all-time", 1);
        assertThat(reply.status()).isEqualTo(200);
        var me = place(reply.body().required("me"));
        return me == null ? 0 : me.metres();
    }

    protected static void isProblem(Api.Reply reply, int status, String code) {
        assertThat(reply.status()).as("%s", reply.body()).isEqualTo(status);
        assertThat(reply.code()).isEqualTo(code);
        assertThat(reply.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(reply.headers().firstValue("Retry-After").orElse(null))
                .isEqualTo(status != 503 ? null : code.equals("being-rebuilt") ? "2" : "1");
    }
}
