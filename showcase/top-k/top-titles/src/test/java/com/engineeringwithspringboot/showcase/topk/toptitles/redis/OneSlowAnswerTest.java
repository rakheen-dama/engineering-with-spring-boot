package com.engineeringwithspringboot.showcase.topk.toptitles.redis;

import static java.util.concurrent.CompletableFuture.supplyAsync;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.toptitles.TitlesProperties;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Wire;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Everybody shares one connection: only a Redis that says nothing at all ends it. */
@ExtendWith(OutputCaptureExtension.class)
class OneSlowAnswerTest {

    private static final List<String> KEYS = List.of("top:slow");

    private final Wire wire = new Wire(com.engineeringwithspringboot.showcase.topk.toptitles.support.Redis.shared().port());
    private final Redis redis = new Redis(new TitlesProperties(null, new TitlesProperties.Redis("127.0.0.1", wire.port(), false, "titles",
            com.engineeringwithspringboot.showcase.topk.toptitles.support.Redis.PASSWORD, Duration.ofMillis(500), Duration.ofSeconds(1))));

    @BeforeEach
    void connect() {
        redis.connect();
        assertThat(redis.fields(KEYS, "json")).hasSize(1);
    }

    @AfterEach
    void close() throws Exception {
        redis.destroy();
        wire.close();
    }

    /** While the late one is waited for, another answer arrives: Redis is there. Its own caller is told, and nobody else notices. */
    @Test
    void endsNobodyElsesConnection(CapturedOutput output) throws Exception {
        wire.delayAnswers(Duration.ofMillis(400));
        var inTime = supplyAsync(() -> redis.fields(KEYS, "json"));
        await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(5)).until(() -> wire.delayed() == 1);
        wire.delayAnswers(Duration.ofMillis(900));
        assertThatThrownBy(() -> redis.fields(KEYS, "json")).isInstanceOf(Redis.Away.class);
        assertThat(inTime.get(5, TimeUnit.SECONDS)).hasSize(1);

        wire.delayAnswers(Duration.ofMillis(100));
        await().atMost(Duration.ofSeconds(3)).ignoreExceptions().until(() -> redis.fields(KEYS, "json").size() == 1);
        assertThat(output.getAll()).doesNotContain("isn't answering");
    }

    /** Not a word for 500 ms: from then on nobody waits. */
    @Test
    void silenceEndsIt(CapturedOutput output) {
        wire.delayAnswers(Duration.ofSeconds(5));
        assertThatThrownBy(() -> redis.fields(KEYS, "json")).isInstanceOf(Redis.Away.class);
        assertThat(output.getAll()).contains("isn't answering");
        long began = System.nanoTime();
        assertThatThrownBy(() -> redis.fields(KEYS, "json")).hasMessageContaining("not connected");
        assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofMillis(100));
    }
}
