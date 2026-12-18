package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import io.lettuce.core.RedisChannelHandler;
import io.lettuce.core.RedisChannelWriter;
import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.protocol.CommandHandler;
import io.lettuce.core.protocol.DefaultEndpoint;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.UnpooledByteBufAllocator;
import io.netty.buffer.UnpooledHeapByteBuf;
import io.netty.channel.Channel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;

/**
 * Redis answers in the order it was asked and never says what the question was. Here five whole answers are lost, because
 * the client has no memory to copy them to; from then on it would give everyone somebody else's. That is the only thing
 * faked: its read buffer refuses to grow for a moment. {@link LostAnswers} must end such a connection: without it, people
 * got other people's sessions, used nonces worked again, and the sign-in took hundreds of guesses.
 */
@DirtiesContext
class SwappedAnswersTest extends EdgeTest {

    private static final GenericContainer<?> OWN = redis();

    @DynamicPropertySource
    static void ownRedis(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", OWN::getHost);
        registry.add("spring.data.redis.port", () -> OWN.getMappedPort(6379));
    }

    @Autowired
    LettuceConnectionFactory connections;

    private final List<Browser> signedIn = new ArrayList<>();
    private final List<String> names = List.of("demo", "other", "operator");

    @BeforeEach
    void signIn() {
        connections.resetConnection();       // one that mixes up its answers would do so for the next test too
        redis.delete(redis.keys("copperbell:*"));
        names.forEach(name -> signedIn.add(Browser.signedIn(port, name)));
    }

    @Test
    void everySessionIsTheOneAskedFor() throws Exception {
        loseOneReadOfAnswers();

        var counts = new ConcurrentHashMap<String, LongAdder>();
        during(2, SwappedAnswersTest::rest, (browser, name) -> count(counts, whose(browser, name)));
        for (int i = 0; i < 3; i++) {
            count(counts, "later " + whose(signedIn.get(i), names.get(i)));
        }

        assertThat(counts).doesNotContainKey("FOREIGN").doesNotContainKey("later FOREIGN").containsKey("later own");
    }

    /** Captured requests are sent again while the merchant's server goes on sending new ones. */
    @Test
    void noNonceWorksTwice() throws Exception {
        var captured = new ArrayList<Signed>();
        for (int i = 0; i < 200; i++) {
            captured.add(Signed.get("/v1/payment-intents/captured-" + i));
            assertThat(send(captured.getLast()).statusCode()).isEqualTo(200);
        }
        SERVICES.received.clear();
        loseOneReadOfAnswers();

        var next = new AtomicInteger();
        var counts = new ConcurrentHashMap<String, LongAdder>();
        during(2, () -> {
            count(counts, "new " + send(Signed.get("/v1/payment-intents/new-" + next.incrementAndGet())).statusCode());
        }, (browser, name) -> {
            var again = captured.get(next.incrementAndGet() % captured.size());
            count(counts, "replayed " + send(again).statusCode());
        });
        long accepted = SERVICES.received.stream().filter(r -> r.target().contains("captured")).count();

        assertThat(accepted).isZero();
        assertThat(counts).as("new ones still work").containsKey("new 200");
    }

    @Test
    void guessingIsStillThrottled() throws Exception {
        loseOneReadOfAnswers();

        var counts = new ConcurrentHashMap<String, LongAdder>();
        var guesser = new Browser(port);
        during(2, () -> {
            var answer = Browser.exchange(guesser.request("POST", "/api/session",
                            "{\"username\":\"demo\",\"password\":\"guess\"}")
                    .header("Cookie", "XSRF-TOKEN=x").header("X-XSRF-TOKEN", "x"));
            count(counts, "guess " + answer.statusCode());
        }, this::whose);

        assertThat(counts.getOrDefault("guess 401", new LongAdder()).sum()).as("guesses that were looked at").isBetween(1L, 10L);
    }

    private static void rest() {
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private interface Call {
        void as(Browser browser, String name);
    }

    /** Thirty at once for some seconds, and ten who do something else. */
    private void during(int seconds, Runnable besides, Call call) throws Exception {
        var until = System.nanoTime() + seconds * 1_000_000_000L;
        var work = new ArrayList<Future<?>>();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int w = 0; w < 30; w++) {
                int who = w % 3;
                work.add(workers.submit(() -> {
                    while (System.nanoTime() < until) {
                        call.as(signedIn.get(who), names.get(who));
                    }
                }));
            }
            for (int w = 0; w < 10; w++) {
                work.add(workers.submit(() -> {
                    while (System.nanoTime() < until) {
                        besides.run();
                    }
                }));
            }
        }
        allWentThrough(work);
    }

    /** A worker that broke off would count nothing, and what nobody counted can't be wrong. */
    private static void allWentThrough(List<Future<?>> work) throws Exception {
        for (var each : work) {
            each.get();
        }
    }

    private String whose(Browser browser, String name) {
        var answer = Browser.exchange(browser.request("GET", "/api/session", null)
                .header("Cookie", Browser.SESSION + "=" + browser.cookies.get(Browser.SESSION)));
        if (answer.statusCode() != 200) {
            return String.valueOf(answer.statusCode());
        }
        return answer.body().contains("\"username\":\"" + name + "\"") ? "own" : "FOREIGN";
    }

    private static void count(Map<String, LongAdder> counts, String what) {
        counts.computeIfAbsent(what, key -> new LongAdder()).increment();
    }

    /** Redis stands still, five people give up after 1 s, Redis goes on: their answers come in one read, which is lost. */
    private void loseOneReadOfAnswers() throws Exception {
        var channel = channel();
        var handler = channel.pipeline().get(CommandHandler.class);
        var armed = new AtomicBoolean();
        var lost = new AtomicInteger();
        var field = CommandHandler.class.getDeclaredField("readBuffer");
        field.setAccessible(true);
        channel.eventLoop().submit(() -> {
            field.set(handler, new UnpooledHeapByteBuf(UnpooledByteBufAllocator.DEFAULT, 65_536, Integer.MAX_VALUE) {
                @Override
                public ByteBuf writeBytes(ByteBuf source) {
                    if (armed.get()) {
                        lost.addAndGet(source.readableBytes());
                        throw new OutOfMemoryError("Cannot reserve direct buffer memory (faked)");
                    }
                    return super.writeBytes(source);
                }
            });
            return null;
        }).sync();

        redis.opsForValue().set("filler", "x".repeat(30_000));
        for (int i = 0; i < 5; i++) {
            redis.opsForValue().get("filler");        // the client reads in larger pieces again: all five answers at once
        }
        var docker = OWN.getDockerClient();
        docker.pauseContainerCmd(OWN.getContainerId()).exec();
        var work = new ArrayList<Future<?>>();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 5; i++) {
                int who = i % 3;
                work.add(workers.submit(() -> whose(signedIn.get(who), names.get(who))));
            }
        } finally {
            armed.set(true);
            docker.unpauseContainerCmd(OWN.getContainerId()).exec();
        }
        allWentThrough(work);
        for (int i = 0, before = -1; i < 100 && (before <= 0 || before != lost.get()); i++) {   // all five, whole
            before = lost.get();
            Thread.sleep(50);
        }
        armed.set(false);
        assertThat(lost.get()).as("bytes lost").isPositive();
    }

    @SuppressWarnings({"unchecked", "deprecation"})     // the connection behind the commands, for this test only
    private Channel channel() throws Exception {
        var commands = (RedisAsyncCommands<byte[], byte[]>) connections.getConnection().getNativeConnection();
        StatefulConnection<byte[], byte[]> connection = commands.getStatefulConnection();
        Object endpoint = ((RedisChannelHandler<byte[], byte[]>) connection).getChannelWriter();
        while (!(endpoint instanceof DefaultEndpoint)) {      // what watches over the timeouts is wrapped around it
            Object inner = null;
            for (Class<?> type = endpoint.getClass(); inner == null; type = type.getSuperclass()) {
                for (var field : type.getDeclaredFields()) {
                    if (RedisChannelWriter.class.isAssignableFrom(field.getType())) {
                        field.setAccessible(true);
                        inner = field.get(endpoint);
                    }
                }
            }
            endpoint = inner;
        }
        var field = DefaultEndpoint.class.getDeclaredField("channel");
        field.setAccessible(true);
        return (Channel) field.get(endpoint);
    }
}
