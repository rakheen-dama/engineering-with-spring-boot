package com.engineeringwithspringboot.showcase.topk.toptitles.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.toptitles.TopTitlesApplication;
import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;

/** One instance of the service as it runs, configured by its variables only. On 127.0.0.1, or another process may have its port there. */
public final class App implements AutoCloseable {

    public static final String TOKEN = "test-token-of-top-titles";

    public final ConfigurableApplicationContext context;
    public final Api api;
    private final Api management;

    /**
     * Neither Kafka nor Redis is there, unless a setting says where.
     *
     * @param more {@code NAME=value}, instead of the usual ones; {@code NAME} alone: a variable that isn't set
     */
    public App(String... more) {
        this(InstantSource.system(), more);
    }

    public App(InstantSource clock, String... more) {
        var settings = new ArrayList<>(List.of("--PORT=0", "--MANAGEMENT_PORT=0", "--server.address=127.0.0.1",
                "--management.server.address=127.0.0.1", "--management.tracing.export.enabled=false", "--LOG_FORMAT=",
                "--KAFKA_BOOTSTRAP_SERVERS=127.0.0.1:1",
                "--REDIS_PORT=1",
                "--TITLES_REDIS_PASSWORD=" + Redis.PASSWORD,
                "--GATEWAY_TO_TITLES_TOKEN=" + TOKEN));
        for (var setting : more) {
            var name = setting.split("=", 2)[0];
            settings.removeIf(usual -> usual.startsWith("--" + name + "="));
            if (!setting.equals(name)) {
                settings.add("--" + setting);
            }
        }
        context = new SpringApplicationBuilder(TopTitlesApplication.class).properties("spring.config.name=" + TopTitlesApplication.CONFIG_NAME)
                .initializers(context -> ((GenericApplicationContext) context).registerBean("testClock", InstantSource.class, () -> clock,
                        definition -> definition.setPrimary(true)))
                .run(settings.toArray(String[]::new));
        api = new Api(port("local.server.port"));
        management = new Api(port("local.management.port"));
    }

    private int port(String name) {
        return context.getEnvironment().getRequiredProperty(name, Integer.class);
    }

    /** From its actuator, on the port of its own. */
    public Api.Reply manage(String path) {
        return management.send("GET", null, path, null);
    }

    public boolean alive() {
        return manage("/actuator/health/liveness").status() == 200;
    }

    public boolean ready() {
        return manage("/actuator/health/readiness").status() == 200;
    }

    public App awaitReady() {
        await("ready").atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(20)).until(this::ready);
        return this;
    }

    public void awaitRevision(String window, long revision) {
        await("revision " + revision).atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(10)).until(() -> {
            var board = api.board(window);
            return board.status() == 200 && board.revision() == revision;
        });
    }

    public static void isProblem(Api.Reply reply, int status, String code) {
        assertThat(reply.status()).as("%s", reply.text()).isEqualTo(status);
        assertThat(reply.code()).isEqualTo(code);
        assertThat(reply.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(reply.headers().firstValue("Retry-After").orElse(null)).isEqualTo(status == 503 ? "1" : null);
    }

    @Override
    public void close() {
        context.close();
    }
}
