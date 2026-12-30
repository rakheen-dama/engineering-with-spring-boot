package com.engineeringwithspringboot.showcase.uber.city.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The city as it runs. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=city", "management.server.port=0", "server.address=127.0.0.1", "management.server.address=127.0.0.1",
        "management.tracing.export.enabled=false", "LOG_FORMAT=",
        "GATEWAY_TO_CITY_TOKEN=" + CityTest.GATEWAY, "RIDE_TO_CITY_TOKEN=" + CityTest.RIDE, "MATCHING_TO_CITY_TOKEN=" + CityTest.MATCHING,
        "DEMO=true"})
public abstract class CityTest {

    public static final String GATEWAY = "test-token-gateway-to-city";
    public static final String RIDE = "test-token-ride-to-city";
    public static final String MATCHING = "test-token-matching-to-city";

    protected static final FakeKerbline KERBLINE = new FakeKerbline();

    @DynamicPropertySource
    static void kerbline(DynamicPropertyRegistry registry) {
        registry.add("KERBLINE_URL", KERBLINE::url);
    }

    @LocalServerPort
    protected int port;
    @LocalManagementPort
    protected int managementPort;
    protected Api api;

    @BeforeEach
    void connect() {
        api = new Api(port);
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
