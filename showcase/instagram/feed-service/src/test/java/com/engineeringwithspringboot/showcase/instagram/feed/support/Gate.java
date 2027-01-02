package com.engineeringwithspringboot.showcase.instagram.feed.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Holds whoever comes by until it is opened, which closing it does too. Every wait has an end. */
public final class Gate implements AutoCloseable {

    private final CountDownLatch arrived;
    private final CountDownLatch open = new CountDownLatch(1);

    public Gate() {
        this(1);
    }

    /** @param expected how many {@link #awaitArrival} waits for */
    public Gate(int expected) {
        this.arrived = new CountDownLatch(expected);
    }

    public void pass() {
        arrived.countDown();
        try {
            open.await(15, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public void awaitArrival() throws InterruptedException {
        assertThat(arrived.await(15, TimeUnit.SECONDS)).as("all who are expected are at the gate").isTrue();
    }

    public void open() {
        open.countDown();
    }

    @Override
    public void close() {
        open();
    }
}
