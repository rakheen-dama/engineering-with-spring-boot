package com.engineeringwithspringboot.showcase.strava.activity.support;

import static java.nio.charset.StandardCharsets.ISO_8859_1;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * In front of the real storage: passes everything on, but refuses or holds the kind of request that the test names. So a job
 * stops between two of its steps, as if it had died there.
 */
public final class StorageDoor {

    private static final StorageDoor SHARED = new StorageDoor();

    private final ServerSocket door;
    private volatile String refused;
    private volatile String held;
    private volatile CountDownLatch arrived = new CountDownLatch(1);
    private volatile CountDownLatch gate = new CountDownLatch(0);

    private StorageDoor() {
        try {
            door = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Thread.ofVirtual().start(() -> {
            while (!door.isClosed()) {
                try {
                    var client = door.accept();
                    var server = new Socket(InetAddress.getLoopbackAddress(), StorageServer.port());
                    Thread.ofVirtual().start(() -> requests(client, server));
                    Thread.ofVirtual().start(() -> answers(server, client));
                } catch (IOException e) {
                    // storage is away: the next one is tried all the same
                }
            }
        });
    }

    public static StorageDoor shared() {
        return SHARED;
    }

    public String url() {
        return "http://127.0.0.1:" + door.getLocalPort();
    }

    /** {@code PUT}, {@code GET} or {@code DELETE}: answered 503 while the test runs. */
    public void refusing(String method, Runnable test) {
        refused = method;
        try {
            test.run();
        } finally {
            refused = null;
        }
    }

    /** The next requests of this kind wait at the door until {@link #letGo}. */
    public void hold(String method) {
        arrived = new CountDownLatch(1);
        gate = new CountDownLatch(1);
        held = method;
    }

    public boolean somebodyWaits() throws InterruptedException {
        return arrived.await(30, TimeUnit.SECONDS);
    }

    public void letGo() {
        held = null;
        gate.countDown();
    }

    private void requests(Socket client, Socket server) {
        try (client; server) {
            var buffer = new byte[64 * 1024];
            for (int n; (n = client.getInputStream().read(buffer)) > 0; ) {
                var line = new String(buffer, 0, Math.min(n, 200), ISO_8859_1);
                if (begins(line, refused)) {
                    client.getOutputStream().write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            .getBytes(ISO_8859_1));
                    return;
                }
                if (begins(line, held)) {
                    arrived.countDown();
                    gate.await(30, TimeUnit.SECONDS);
                }
                server.getOutputStream().write(buffer, 0, n);
            }
        } catch (IOException e) {
            // one side has hung up
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean begins(String line, String method) {
        return method != null && line.startsWith(method + " /routes/");
    }

    private static void answers(Socket server, Socket client) {
        try (server; client) {
            server.getInputStream().transferTo(client.getOutputStream());
        } catch (IOException e) {
            // one side has hung up
        }
    }
}
