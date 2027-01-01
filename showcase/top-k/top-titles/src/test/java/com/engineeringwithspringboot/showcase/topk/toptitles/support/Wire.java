package com.engineeringwithspringboot.showcase.topk.toptitles.support;

import static java.nio.charset.StandardCharsets.ISO_8859_1;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The network between the service and Redis. It can do something at the moment a certain command passes, and it can keep what
 * was sent and deliver it much later, when its sender has long given up.
 */
public final class Wire implements AutoCloseable {

    private record Moment(String text, Runnable what) {
    }

    private static final class Line {
        private volatile CountDownLatch held = new CountDownLatch(0);
        private volatile boolean deaf;
    }

    private final ServerSocket door;
    private final List<Line> lines = new CopyOnWriteArrayList<>();
    private final AtomicReference<Moment> moment = new AtomicReference<>();
    private final ScheduledExecutorService later = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());
    private final AtomicInteger delayed = new AtomicInteger();
    private volatile Duration delay = Duration.ZERO;

    public Wire(int port) {
        try {
            door = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Thread.ofVirtual().start(() -> {
            while (!door.isClosed()) {
                Socket client = null;
                try {
                    client = door.accept();
                    var from = client;
                    var server = new Socket(InetAddress.getLoopbackAddress(), port);
                    var line = new Line();
                    lines.add(line);
                    Thread.ofVirtual().start(() -> pass(from, server, line, true));
                    Thread.ofVirtual().start(() -> pass(server, from, line, false));
                } catch (IOException e) {
                    hangUp(client);                          // nobody is there, as if there were no wire
                }
            }
        });
    }

    public int port() {
        return door.getLocalPort();
    }

    /** Once: right before the command with this text goes on, {@code what} is done. */
    public void before(String text, Runnable what) {
        moment.set(new Moment(text, what));
    }

    public boolean happened() {
        return moment.get() == null;
    }

    /** What is sent on the connections there are now is kept until {@link #deliver}. New connections work. */
    public void hold() {
        lines.forEach(line -> line.held = new CountDownLatch(1));
    }

    /** Every answer from now on arrives so much later; many can be on their way. */
    public void delayAnswers(Duration by) {
        delay = by;
    }

    /** How many answers were ever sent on their way like that. */
    public int delayed() {
        return delayed.get();
    }

    /** Answers on the connections there are now get lost. New connections work. */
    public void loseAnswers() {
        lines.forEach(line -> line.deaf = true);
    }

    public void deliver() {
        lines.forEach(line -> line.held.countDown());
    }

    private void pass(Socket from, Socket to, Line line, boolean asking) {
        try (from; to) {
            var buffer = new byte[256 * 1024];
            for (int n; (n = from.getInputStream().read(buffer)) > 0; ) {
                if (!asking && line.deaf) {
                    continue;
                }
                if (asking) {
                    var next = moment.get();
                    if (next != null && new String(buffer, 0, n, ISO_8859_1).contains(next.text)
                            && moment.compareAndSet(next, null)) {
                        next.what.run();
                    }
                    line.held.await(60, TimeUnit.SECONDS);
                }
                if (!asking && !delay.isZero()) {
                    var answer = Arrays.copyOf(buffer, n);
                    later.schedule(() -> {
                        to.getOutputStream().write(answer);
                        return null;
                    }, delay.toMillis(), TimeUnit.MILLISECONDS);
                    delayed.incrementAndGet();
                    continue;
                }
                to.getOutputStream().write(buffer, 0, n);
            }
        } catch (IOException e) {
            // one side has hung up
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void hangUp(Socket client) {
        try {
            if (client != null) {
                client.close();
            }
        } catch (IOException e) {
            // gone already
        }
    }

    @Override
    public void close() throws IOException {
        deliver();
        door.close();
        later.shutdownNow();
    }
}
