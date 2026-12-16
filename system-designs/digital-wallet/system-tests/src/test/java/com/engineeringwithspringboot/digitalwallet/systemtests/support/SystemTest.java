package com.engineeringwithspringboot.digitalwallet.systemtests.support;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;

/**
 * One system per test class: {@link #configure} chooses the options. The tests act as the wallet's client app
 * (through the gateway), as the outside world (the payment network's faults), and as an operator reading what each
 * part reports. Each test opens its own accounts, so tests in one class don't interfere.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class SystemTest {

    protected SystemUnderTest system;
    protected Api api;
    protected NetworkAdmin network;
    protected Books books;
    protected final Seams seams = new Seams();

    /** The episode's options. */
    protected void configure(SystemUnderTest.Builder system) {
    }

    @BeforeAll
    void startSystem() {
        var builder = SystemUnderTest.builder()
                .bean(Service.WALLET, seams)
                .bean(Service.FUNDING, seams)
                .bean(Service.NOTIFICATION, seams);
        configure(builder);
        system = builder.start();
        api = new Api(system.uri(Service.GATEWAY));
        network = new NetworkAdmin(system.uri(Service.NETWORK));
        books = new Books(system, network);
    }

    @AfterAll
    void stopSystem() {
        if (system != null) {
            system.close();
        }
    }
}
