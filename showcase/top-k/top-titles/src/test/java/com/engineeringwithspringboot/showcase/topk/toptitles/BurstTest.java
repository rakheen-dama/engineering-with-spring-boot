package com.engineeringwithspringboot.showcase.topk.toptitles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.Api;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.App;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Contract;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Counter;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Redis;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Together;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/**
 * The jar in a container with compose's limits, just started, and everybody asks at once. One CPU is busy with others' lists for
 * longer than an answer of Redis may take: that is our lateness, and no reason to call Redis gone. Kafka isn't there; Redis is
 * filled by hand, with lists as long as they get.
 */
class BurstTest {

    private static final List<String> SHEETS = Stream.of(IntStream.rangeClosed(23, 30).mapToObj("day/2026-12-%02d"::formatted),
            IntStream.range(0, 24).mapToObj("hour/2026-12-30T%02dZ"::formatted), Stream.of("month/2026-11", "month/2026-10")).flatMap(s -> s).toList();

    @Test
    void aHealthyRedisIsNeverCalledGone() {
        try (var network = Network.newNetwork(); var app = app(network)) {
            var redis = Redis.notStarted().on(network);
            try {
                redis.start();
                fill(redis);
                app.start();
                var api = new Api(app.getMappedPort(31103));
                await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(50)).ignoreExceptions()
                        .until(() -> new Api(app.getMappedPort(31153)).send("GET", null, "/actuator/health/readiness", null).status() == 200);
                var sheets = SHEETS.stream().map(sheet -> "/v1/sheets/" + sheet + "?limit=1000").toList();
                var boards = Counter.WINDOWS.stream().map(window -> "/v1/board/" + window + "?limit=1000").toList();
                var everything = new ArrayList<>(sheets);
                everything.addAll(boards);
                everything.add("/v1/sheets");
                var mixed = IntStream.range(0, 100).mapToObj(i -> i % 5 == 0 ? "/v1/titles/hw-0001" : sheets.get(i % sheets.size())).toList();

                burst(api, "cold, everything there is", everything);
                for (int round = 1; round <= 3; round++) {
                    burst(api, "100 sheets, " + round, IntStream.range(0, 100).mapToObj(i -> sheets.get(i % sheets.size())).toList());
                }
                burst(api, "sheets and titles", mixed);
                burst(api, "100 titles", IntStream.range(0, 100).mapToObj(_ -> "/v1/titles/hw-0001").toList());
                assertThat(app.getLogs()).doesNotContain("Redis isn't answering");
            } finally {
                redis.stop();
            }
        }
    }

    /** Too much at once may be said, but never that there are no figures, and never after the gateway has given up. */
    private static void burst(Api api, String what, List<String> paths) {
        record Answer(String said, Duration took) {
        }
        var answers = Together.run(paths.size(), i -> {
            long began = System.nanoTime();
            var answer = api.get(paths.get(i));
            return new Answer(answer.status() + (answer.status() == 200 ? "" : " " + answer.code()), Duration.ofNanos(System.nanoTime() - began));
        });
        var said = new TreeMap<String, Integer>();
        answers.forEach(answer -> said.merge(answer.said(), 1, Integer::sum));
        var slowest = answers.stream().map(Answer::took).max(Duration::compareTo).orElseThrow();
        System.out.printf("%s: %s, slowest %d ms%n", what, said, slowest.toMillis());
        assertThat(said.keySet()).as(what).isSubsetOf("200", "503 busy").contains("200");
        assertThat(slowest).as(what).isLessThan(Duration.ofSeconds(2));
    }

    private static void fill(Redis redis) {
        for (var window : Counter.WINDOWS) {
            put(redis, "board:" + window, Counter.withTitles(Counter.board(window, 5), 1_000).toString());
        }
        var list = Counter.list(5, 5);
        var heads = list.putArray("sheets");
        for (var name : SHEETS) {
            var sheet = Counter.withTitles(Counter.sheet(5), 1_000).put("kind", name.split("/")[0]).put("id", name.split("/")[1]);
            put(redis, "sheet:" + name.replace('/', ':'), sheet.toString());
            var head = sheet.deepCopy();
            head.remove(List.of("titles", "zone", "computedAt", "countedUpTo"));
            heads.add(head);
        }
        put(redis, "sheets", list.toString());
        redis.commands().set("top:full", "1");
    }

    private static void put(Redis redis, String key, String json) {
        redis.commands().hset("top:" + key, Map.of("revision", "5", "json", json));
    }

    private static GenericContainer<?> app(Network network) {
        var compose = Contract.compose("top-titles");
        @SuppressWarnings("unchecked") var environment = (Map<String, String>) compose.get("environment");
        return new GenericContainer<>("eclipse-temurin:25-jdk").withNetwork(network).withExposedPorts(31103, 31153)
                .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(Long.parseLong(compose.get("mem_limit").toString().replace("m", "")) << 20).withNanoCPUs(Integer.parseInt(compose.get("cpus").toString()) * 1_000_000_000L))
                .withCopyFileToContainer(MountableFile.forHostPath(Path.of(System.getProperty("top-titles.jar"))), "/app.jar")
                .withEnv(Map.of("JAVA_TOOL_OPTIONS", environment.get("JAVA_TOOL_OPTIONS"), "REDIS_HOST", "redis", "REDIS_PORT", "6379",
                        "TITLES_REDIS_PASSWORD", Redis.PASSWORD, "GATEWAY_TO_TITLES_TOKEN", App.TOKEN,
                        "KAFKA_BOOTSTRAP_SERVERS", "127.0.0.1:1", "LOG_FORMAT", "", "TRACING_SAMPLING", "0"))
                .withCommand("java", "-jar", "/app.jar").waitingFor(Wait.forListeningPorts(31153)).withStartupTimeout(Duration.ofMinutes(2));
    }
}
