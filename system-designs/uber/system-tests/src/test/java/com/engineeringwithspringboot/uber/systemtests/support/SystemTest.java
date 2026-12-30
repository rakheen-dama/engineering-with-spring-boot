package com.engineeringwithspringboot.uber.systemtests.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.uber.city.Place;
import com.engineeringwithspringboot.uber.city.phone.Phone;
import com.engineeringwithspringboot.uber.city.phone.Phones;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;

/**
 * One system per test class: {@link #configure} chooses the options; the tests put drivers with their phones into the
 * city, ask for rides as riders do, through the gateway, and look at what ride-service wrote down. location-service's
 * clock only moves when a test moves it, so nobody is forgotten because the machine is slow.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class SystemTest {

    protected static final Place CENTRE = new Place(-26.2041, 28.0473);

    protected SystemUnderTest system;
    protected Api api;
    protected Offers offers;
    protected TestClock clock;

    /** The episode's options. */
    protected void configure(SystemUnderTest.Builder system) {
    }

    @BeforeAll
    void startSystem() {
        clock = new TestClock(Instant.parse("2026-12-30T17:00:00Z"));
        var builder = SystemUnderTest.builder().bean(Service.LOCATION, clock);
        configure(builder);
        system = builder.start();
        api = new Api(system.uri(Service.GATEWAY));
        offers = new Offers(system);
    }

    @AfterAll
    void stopSystem() {
        if (system != null) {
            system.close();
        }
    }

    /** A driver who has just come on duty: their phone has said where they are. */
    protected Phone driver(String driverId, Place place) {
        var phone = system.bean(Service.CITY, Phones.class).driver(driverId, place);
        assertThat(phone.ping(clock.instant())).as("the ping of " + driverId).isTrue();
        return phone;
    }

    /** In the place of a service that is stopped: takes one call on its port, and hangs up. */
    protected void hangUpOnce(Service stopped) throws IOException {
        try (var port = new ServerSocket(system.uri(stopped).getPort(), 1, InetAddress.getByName("127.0.0.1"))) {
            port.setSoTimeout(10_000);
            port.accept().close();
        }
    }

    /** Waits until {@code actual} equals {@code expected}. A read that fails meanwhile counts as "not yet". */
    protected static <T> void eventually(String what, Duration within, Supplier<T> actual, T expected) {
        await().alias(what).atMost(within).pollInterval(Duration.ofMillis(50))
                .ignoreExceptions().untilAsserted(() -> assertThat(actual.get()).as(what).isEqualTo(expected));
    }

    protected static <T> void eventually(String what, Supplier<T> actual, T expected) {
        eventually(what, Duration.ofSeconds(10), actual, expected);
    }
}
