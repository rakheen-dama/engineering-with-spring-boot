package com.engineeringwithspringboot.showcase.strava.activity.events;

import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.activity.ActivityProperties;
import com.engineeringwithspringboot.showcase.strava.activity.support.ActivityTest;
import com.engineeringwithspringboot.showcase.strava.activity.support.Api;
import com.engineeringwithspringboot.showcase.strava.activity.support.Contract;
import com.engineeringwithspringboot.showcase.strava.activity.support.Kafka;
import com.engineeringwithspringboot.showcase.strava.activity.support.Postgres;
import com.engineeringwithspringboot.showcase.strava.activity.support.Recording;
import com.engineeringwithspringboot.showcase.strava.activity.support.Together;
import com.engineeringwithspringboot.showcase.strava.activity.support.TraceContexts;
import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** contracts/events.md: what is told, in which order, whatever happens to Kafka. With a Kafka and databases of its own. */
@DirtiesContext
@TestPropertySource(properties = {"management.tracing.export.enabled=true", "TRACING_SAMPLING=1.0",
        "OTLP_TRACES_ENDPOINT=http://127.0.0.1:9/v1/traces"})
class EventsTest extends ActivityTest {

    private static final String ACTIVITIES = "fellmark.activities";
    private static final String FRIENDSHIPS = "fellmark.friendships";
    private static final Kafka KAFKA = new Kafka();

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        Postgres.another("events");
        registry.add("spring.kafka.bootstrap-servers", KAFKA::address);
        registry.add("activity.database.urls", () -> Postgres.urls("events"));
    }

    @AfterAll
    static void stop() {
        KAFKA.close();
    }

    @Autowired
    Topics topics;
    @Autowired
    KafkaTemplate<String, String> kafka;
    @Autowired
    KafkaAdmin admin;
    @Autowired
    TraceContexts traces;
    @Autowired
    ActivityProperties properties;

    @BeforeEach
    void everythingIsSent() {
        awaitSent();
    }

    private long waiting() {
        return shards.all().stream().mapToLong(shard -> shard.db().sql("SELECT count(*) FROM outbox").query(Long.class).single()).sum();
    }

    private void awaitSent() {
        await("the outboxes to be empty").atMost(Duration.ofSeconds(90)).until(() -> waiting() == 0);
    }

    private static List<ConsumerRecord<String, String>> told(String topic, String key) {
        return KAFKA.read(topic).stream().filter(message -> message.key().equals(key)).toList();
    }

    private static long number(ConsumerRecord<String, String> message, String field) {
        return Api.JSON.readTree(message.value()).required(field).asLong();
    }

    @Override
    protected String database(String athlete) {
        return super.database(athlete).replace("activity_", "events_");
    }

    @Test
    void theTopicsAreAsAgreed() throws Exception {
        assertThat(KAFKA.partitions(ACTIVITIES)).isEqualTo(4);
        assertThat(KAFKA.setting(ACTIVITIES, "retention.ms")).isEqualTo(String.valueOf(Duration.ofDays(7).toMillis()));
        assertThat(KAFKA.partitions(FRIENDSHIPS)).isEqualTo(1);
        assertThat(KAFKA.setting(FRIENDSHIPS, "cleanup.policy")).isEqualTo("compact");
    }

    /** One event per change, none for what changed nothing, each as its schema says and with the trace of its request. */
    @Test
    void whatIsTold() {
        var ada = athlete("NO");
        var ben = athlete();
        var run = Recording.run(1, 30, hoursAgo(2));
        api.points(ada, run, 0, 30).ok();
        api.send("PUT", ada, Api.path(ada, run.id()), run.complete(), "traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01").ok();
        api.complete(ada, run).ok();
        for (var type : List.of("RUN", "RIDE", "RIDE")) {
            api.patch(ada, Api.path(ada, run.id()), "{\"type\":\"" + type + "\"}").ok();
        }
        api.delete(ada, Api.path(ada, run.id())).ok();
        api.delete(ada, Api.path(ada, run.id())).ok();
        for (int i = 0; i < 2; i++) {
            api.put(ada, "/api/friends/" + ben, null).ok();
        }
        for (int i = 0; i < 2; i++) {
            api.delete(ada, "/api/friends/" + ben).ok();
        }
        awaitSent();

        var activities = told(ACTIVITIES, ada);
        assertThat(activities.stream().map(m -> number(m, "version"))).containsExactly(1L, 2L, 3L);
        assertThat(activities).allSatisfy(message -> fits("activity", message.value()));
        var last = Api.JSON.readTree(activities.getLast().value());
        assertThat(last.required("state").asString() + last.required("type").asString() + last.required("country").asString()).isEqualTo("DELETEDRIDENO");
        assertThat(Kafka.header(activities.getFirst(), "traceparent")).matches("00-0af7651916cd43dd8448eb211c80319c-[0-9a-f]{16}-01");

        var friendships = told(FRIENDSHIPS, ada + "|" + ben);
        assertThat(friendships).hasSize(2).allSatisfy(message -> fits("friendship", message.value()));
        assertThat(number(friendships.getLast(), "version")).isGreaterThan(number(friendships.getFirst(), "version"));
        assertThat(Api.JSON.readTree(friendships.getLast().value()).required("accepted").asBoolean()).isFalse();
    }

    /** Somebody moves: what they saved before stays on the old country's board, whatever they do to it. */
    @Test
    void anActivityKeepsTheCountryItWasSavedIn() {
        var ada = athlete("GB");
        var before = Recording.run(3, 5, hoursAgo(5));
        var after = Recording.run(4, 5, hoursAgo(4));
        api.save(ada, before);
        api.introduce(ada, "NO");
        api.save(ada, after);
        api.patch(ada, Api.path(ada, before.id()), "{\"type\":\"RIDE\"}").ok();
        api.delete(ada, Api.path(ada, before.id())).ok();
        awaitSent();
        assertThat(told(ACTIVITIES, ada).stream().map(m -> Api.JSON.readTree(m.value()))
                .map(e -> (e.get("activityId").asString().equals(before.id().toString()) ? "before " : "after ") + e.get("version") + " " + e.get("country").asString()))
                .containsExactly("before 1 GB", "after 1 NO", "before 2 GB", "before 3 GB");
    }

    private static void fits(String schema, String json) {
        assertThat(SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(Contract.read("events/" + schema + ".schema.json"), InputFormat.JSON).validate(json, InputFormat.JSON)).isEmpty();
    }

    /** J6: saving goes on as usual, nothing is held open meanwhile, and everybody hears of everything, in order. */
    @Test
    void kafkaGoesAndComesBack() {
        var ada = athlete();
        var runs = new ArrayList<Recording>();
        KAFKA.kill();
        try {
            for (int i = 0; i < 8; i++) {
                runs.add(Recording.run(i, 5, hoursAgo(10 - i)));
                api.save(ada, runs.get(i));
            }
            api.patch(ada, Api.path(ada, runs.getFirst().id()), "{\"type\":\"RIDE\"}").ok();
            assertThat(api.get(ada, "/api/feed?of=me").ids()).hasSize(8);
            assertThat(waiting()).isEqualTo(9);
            // The batch that met the outage ends; from then on no transaction is open for longer than a moment.
            await().atMost(Duration.ofSeconds(20)).during(Duration.ofSeconds(4)).pollInterval(Duration.ofMillis(100)).until(() -> openForAWhile() == 0);
            assertThat(waiting()).isEqualTo(9);
        } finally {
            KAFKA.startAgain();
        }
        awaitSent();
        var order = new ArrayList<>(runs.stream().map(r -> r.id() + " 1").toList());
        order.add(runs.getFirst().id() + " 2");
        assertThat(new LinkedHashSet<>(told(ACTIVITIES, ada).stream()
                .map(m -> Api.JSON.readTree(m.value()).required("activityId").asString() + " " + number(m, "version")).toList()))
                .as("each once or again, never out of order").containsExactlyElementsOf(order);
    }

    private long openForAWhile() {
        return shards.all().getFirst().db().sql("""
                SELECT count(*) FROM pg_stat_activity WHERE datname LIKE 'events_%' AND usename = 'activity' AND now() - xact_start > interval '500 ms'""")
                .query(Long.class).single();
    }

    /** Three relays at once, each shard's events sent by one of them at a time: nobody's overtake each other. */
    @Test
    void relaysDontSendTheSameEvents() {
        var shard = shards.all().getFirst();
        shard.db().sql("""
                INSERT INTO outbox (topic, key, payload)
                SELECT 'fellmark.activities', 'key-' || n % 10, '{"n": ' || n || '}' FROM generate_series(1, 6000) AS n""").update();
        Together.run(2, i -> {                                       // and the scheduled one
            var producers = kafka.getProducerFactory().copyWithConfigurationOverride(Map.<String, Object>of());
            var template = new KafkaTemplate<>(producers);
            var relay = new OutboxRelay(shards, template, new Broker(admin, template, properties), traces);
            for (int run = 0; run < 2_000 && waiting() > 0; run++) {
                relay.run();
            }
            return null;
        });
        awaitSent();
        for (int key = 0; key < 10; key++) {
            var of = key;
            assertThat(told(ACTIVITIES, "key-" + key).stream().map(m -> number(m, "n")))
                    .containsExactlyElementsOf(IntStream.rangeClosed(1, 6_000).filter(n -> n % 10 == of).mapToObj(n -> (long) n).toList());
        }
    }

    /**
     * Kafka refuses the fourth and takes what was sent after it. Those go again behind it: were they forgotten because Kafka
     * has them, the older event would be the pair's last, and all that a compacted topic keeps.
     */
    @Test
    void whatCameAfterAFailureIsSentAgainBehindIt() throws Exception {
        var shard = shards.all().getFirst();
        KAFKA.limit(FRIENDSHIPS, 2_000);
        try {
            shard.db().sql("""
                    INSERT INTO outbox (topic, key, payload) SELECT 'fellmark.friendships', 'a|b', '{"n": ' || n || ', "filler": "'
                    || CASE n WHEN 4 THEN (SELECT string_agg(md5(i::text), '') FROM generate_series(1, 100) i) ELSE '' END || '"}'
                    FROM generate_series(1, 8) AS n ORDER BY n""").update();
            await().atMost(Duration.ofSeconds(30)).until(() -> told(FRIENDSHIPS, "a|b").stream().anyMatch(m -> number(m, "n") == 8));
            await().atMost(Duration.ofSeconds(10)).until(() -> waiting() <= 5);
        } finally {
            KAFKA.limit(FRIENDSHIPS, 1_000_000);
        }
        awaitSent();
        var told = told(FRIENDSHIPS, "a|b").stream().map(m -> number(m, "n")).toList();
        assertThat(told.subList(0, 3)).containsExactly(1L, 2L, 3L);
        assertThat(told.indexOf(5L)).as("the fifth was there before the fourth").isLessThan(told.indexOf(4L));
        assertThat(told.subList(told.lastIndexOf(4L), told.size())).containsExactly(4L, 5L, 6L, 7L, 8L);
    }

    /** Two changes of the same athlete's: the first has its place in the outbox but isn't committed, so the second waits. */
    @Test
    void anEventNeverOvertakesAnEarlierOne() throws Exception {
        var ada = athlete();
        var first = Recording.run(2, 5, hoursAgo(5));
        api.points(ada, first, 0, 5).ok();
        try (var slow = Postgres.open(database(ada))) {
            slow.setAutoCommit(false);
            try (var statement = slow.createStatement()) {
                statement.execute("SELECT pg_advisory_xact_lock(hashtextextended('outbox|" + ACTIVITIES + "|" + ada + "', 0))");
                statement.execute("INSERT INTO outbox (topic, key, payload) VALUES ('" + ACTIVITIES + "', '" + ada + "', '{\"version\": 0}')");
                var save = Together.start(1, i -> api.complete(ada, first));
                await().atMost(Duration.ofSeconds(2)).until(() -> {
                    try (var rows = statement.executeQuery("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()"
                            + " AND wait_event_type = 'Lock'")) {
                        rows.next();
                        return rows.getInt(1) == 1 || save.getFirst().isDone();
                    }
                });
                if (save.getFirst().isDone()) {
                    await().atMost(Duration.ofSeconds(10)).until(() -> waiting() == 0);         // it got past, and is sent already
                }
                slow.commit();
                Together.results(save).getFirst().ok();
            }
        }
        awaitSent();
        assertThat(told(ACTIVITIES, ada).stream().map(m -> number(m, "version"))).containsExactly(0L, 1L);
    }

    private Map<String, String> newestOfEachPair() {
        return KAFKA.read(FRIENDSHIPS).stream().filter(m -> m.key().startsWith("athlete-"))
                .collect(toMap(ConsumerRecord::key, m -> number(m, "version") + " " + Api.JSON.readTree(m.value()).get("accepted").asBoolean(), (older, newer) -> newer));
    }

    private Map<String, String> friendships() {
        return shards.all().stream().flatMap(shard -> shard.db().sql("SELECT athlete_id || '|' || friend_id AS pair, version || ' ' || accepted AS said FROM friendships")
                .query((row, n) -> Map.entry(row.getString(1), row.getString(2))).list().stream()).collect(toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private void makeAnew() throws Exception {
        KAFKA.delete(FRIENDSHIPS);
        await().atMost(Duration.ofSeconds(20)).ignoreExceptions().until(() -> {
            admin.createOrModifyTopics(new NewTopic(FRIENDSHIPS, 1, (short) 1)
                    .configs(Map.of("cleanup.policy", "compact")));
            return KAFKA.read(FRIENDSHIPS).isEmpty();
        });
    }

    /**
     * Kafka lost its data. The first time one shard can't tell its part: the others do, and it is made up for later, without the
     * others telling theirs again. In the end the topic has the newest of every pair, withdrawn ones too.
     */
    @Test
    void aTopicThatWasMadeAnewHearsEverythingAgain() throws Exception {
        var people = IntStream.range(0, 12).mapToObj(i -> athlete()).toList();
        for (int i = 0; i < 12; i++) {
            api.put(people.get(i), "/api/friends/" + people.get((i + 1) % 12), null).ok();
            if (i % 3 == 0) {
                api.delete(people.get(i), "/api/friends/" + people.get((i + 1) % 12)).ok();
            }
        }
        awaitSent();
        makeAnew();

        var stuck = shards.of(people.getFirst());
        try (var other = Postgres.open(database(people.getFirst()))) {
            other.setAutoCommit(false);
            try (var statement = other.createStatement()) {
                statement.execute("LOCK TABLE friendships IN ROW EXCLUSIVE MODE");                     // somebody is changing one
                assertThat(topics.look()).as("told by every shard").isFalse();
            }
            awaitSent();
            assertThat(newestOfEachPair().keySet()).as("by the others").containsExactlyInAnyOrderElementsOf(
                    friendships().keySet().stream().filter(pair -> shards.of(pair.split("\\|")[0]) != stuck).toList());
            other.rollback();
        }
        assertThat(topics.look()).isTrue();
        awaitSent();
        assertThat(newestOfEachPair()).isEqualTo(friendships());
        assertThat(KAFKA.read(FRIENDSHIPS)).as("the other shards told theirs once").hasSize(friendships().size());
        assertThat(topics.look()).isTrue();
        assertThat(waiting()).as("the topic is known by now").isZero();
        assertThat(KAFKA.read(FRIENDSHIPS)).allSatisfy(message -> fits("friendship", message.value()));
    }

    /** Friendships change while everything is told again, by two instances: the last event of every pair is its newest. */
    @Test
    void changesDuringTheRetellingComeLast() throws Exception {
        var people = IntStream.range(0, 8).mapToObj(i -> athlete()).toList();
        people.forEach(one -> people.stream().filter(other -> !other.equals(one)).forEach(other -> api.put(one, "/api/friends/" + other, null).ok()));
        awaitSent();
        makeAnew();
        var anotherInstances = new Topics(shards, admin, kafka, new Broker(admin, kafka, properties), properties);
        Together.run(10, i -> {
            if (i < 2) {
                return (i == 0 ? topics : anotherInstances).look();
            }
            for (var other : people) {
                if (!other.equals(people.get(i - 2))) {
                    assertThat(api.delete(people.get(i - 2), "/api/friends/" + other).status()).isIn(204, 503);
                }
            }
            return true;
        });
        await().atMost(Duration.ofSeconds(30)).until(topics::look);
        awaitSent();
        assertThat(newestOfEachPair()).isEqualTo(friendships());
    }
}
