package com.engineeringwithspringboot.realtimeupdates.client;

import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * A test stand-in for a browser tab watching one room. It records every message exactly as it
 * arrives (duplicates and order included) so contracts can judge what the transport did. Like a
 * browser, it reconnects by itself when the server ends a connection, sending its cursor.
 */
public abstract class RoomClient implements AutoCloseable {

    protected final Supplier<URI> base;
    protected final String strategy;
    protected final long roomId;
    protected final AtomicLong cursor = new AtomicLong();

    private final List<Message> received = new CopyOnWriteArrayList<>();
    private final Map<String, Long> receivedAt = new ConcurrentHashMap<>();
    private final AtomicInteger serverEnded = new AtomicInteger();
    private final AtomicInteger connections = new AtomicInteger();
    private final CountDownLatch firstConnect = new CountDownLatch(1);
    private volatile boolean running;
    private volatile Thread loop;

    protected RoomClient(Supplier<URI> base, String strategy, long roomId) {
        this.base = base;
        this.strategy = strategy;
        this.roomId = roomId;
    }

    /** One connection (or one poll). Returns when it ends; throws if it failed. */
    protected abstract void connectOnce() throws Exception;

    /** Drops the current connection right now, without any goodbye. */
    protected abstract void abort();

    public RoomClient start() {
        running = true;
        loop = Thread.ofVirtual().name("client-room-" + roomId).start(this::run);
        return this;
    }

    private void run() {
        while (running) {
            try {
                connectOnce();
            } catch (Exception e) {
                if (!running) return;
                pause(Duration.ofMillis(100));
            }
        }
    }

    protected void connected() {
        connections.incrementAndGet();
        firstConnect.countDown();
    }

    /** The server ended a stream on its own (timeout, eviction, shutdown). */
    protected void serverEndedConnection() {
        if (running) serverEnded.incrementAndGet();
    }

    protected void deliver(Message message) {
        received.add(message);
        receivedAt.putIfAbsent(message.body(), System.nanoTime());
        cursor.accumulateAndGet(message.seq(), Math::max);
    }

    public void awaitConnected() throws InterruptedException {
        if (!firstConnect.await(10, TimeUnit.SECONDS)) throw new IllegalStateException(getClass().getSimpleName() + " never connected");
    }

    /** Waits until the client has connected {@code n} times in all (reconnects included). */
    public void awaitConnections(int n) {
        var deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (connections.get() < n) {
            if (System.nanoTime() > deadline) throw new IllegalStateException("only " + connections.get() + " of " + n + " connections");
            pause(Duration.ofMillis(10));
        }
    }

    /** The network goes away: the connection drops and the client stops, keeping its cursor. */
    public void disconnect() throws InterruptedException {
        running = false;
        abort();
        var thread = loop;
        if (thread != null) {
            thread.interrupt();
            thread.join(Duration.ofSeconds(5));
        }
    }

    /** The network is back: carry on from the cursor. */
    public void reconnect() {
        start();
    }

    public List<Message> received() {
        return List.copyOf(received);
    }

    public List<Long> receivedIds() {
        return received.stream().map(Message::id).toList();
    }

    public Optional<Long> receivedAtNanos(String body) {
        return Optional.ofNullable(receivedAt.get(body));
    }

    public boolean has(String body) {
        return receivedAt.containsKey(body);
    }

    public int serverEndedConnections() {
        return serverEnded.get();
    }

    public long roomId() {
        return roomId;
    }

    @Override
    public void close() {
        try {
            disconnect();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    protected static void pause(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
