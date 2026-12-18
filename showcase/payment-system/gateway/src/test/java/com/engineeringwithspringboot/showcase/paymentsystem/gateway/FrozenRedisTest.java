package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;

/**
 * Redis stands still with its connections open. Each question to it holds on to its request until it is answered, so only
 * 400 are kept ({@code RedisClient}): without a bound they filled the heap within half a minute, and the gateway died.
 * More requests at once and more patience than in production, so that nobody gives up before the bound is reached.
 */
@DirtiesContext
@TestPropertySource(properties = {"api.max-concurrent-requests=1000", "spring.data.redis.timeout=20s"})
class FrozenRedisTest extends EdgeTest {

    private static final int KEPT = 400;
    private static final int TOO_MANY = 100;
    private static final GenericContainer<?> OWN = redis();

    @DynamicPropertySource
    static void ownRedis(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", OWN::getHost);
        registry.add("spring.data.redis.port", () -> OWN.getMappedPort(6379));
    }

    @Test
    void oneQuestionTooManyIsRefusedAtOnceAndTheOthersAreAnsweredLater() throws Exception {
        var demo = Browser.signedIn(port, "demo");
        var docker = OWN.getDockerClient();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> answers;
            docker.pauseContainerCmd(OWN.getContainerId()).exec();
            try {
                answers = askAtOnce(KEPT + TOO_MANY, demo, workers);
                await("refused long before Redis' 20 s are up").atMost(Duration.ofSeconds(10))
                        .until(() -> answers.stream().filter(Future::isDone).count() >= TOO_MANY);
                for (var refused : answers.stream().filter(Future::isDone).toList()) {
                    assertThat(refused.get()).isEqualTo(503);
                }
            } finally {
                docker.unpauseContainerCmd(OWN.getContainerId()).exec();
            }
            int served = 0;
            for (var answer : answers) {
                served += answer.get() == 200 ? 1 : 0;
            }
            assertThat(served).as("those that were kept").isEqualTo(KEPT);
        }
        assertThat(demo.get("/api/session").statusCode()).isEqualTo(200);
        assertThat(send(Signed.get("/v1/balance")).statusCode()).isEqualTo(200);
    }

    private List<Future<Integer>> askAtOnce(int many, Browser demo, ExecutorService workers) {
        var session = Browser.SESSION + "=" + demo.cookies.get(Browser.SESSION);
        return IntStream.range(0, many).mapToObj(i -> workers.submit(() -> Browser.exchange(
                demo.request("GET", "/api/session", null).header("Cookie", session)).statusCode())).toList();
    }
}
