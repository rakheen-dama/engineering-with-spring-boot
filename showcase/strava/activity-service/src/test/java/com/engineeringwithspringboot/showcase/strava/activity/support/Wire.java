package com.engineeringwithspringboot.showcase.strava.activity.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** A connection to something, through here: once it is frozen nothing gets through any more, and nobody hangs up either. */
public final class Wire implements AutoCloseable {

    private final ServerSocket door;
    private final CountDownLatch end = new CountDownLatch(1);
    private volatile boolean frozen;

    public Wire(String host, int port) {
        try {
            door = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Thread.ofVirtual().start(() -> {
            while (!door.isClosed()) {
                try {
                    var client = door.accept();
                    var server = new Socket(host, port);
                    Thread.ofVirtual().start(() -> pass(client, server));
                    Thread.ofVirtual().start(() -> pass(server, client));
                } catch (IOException e) {
                    // closed
                }
            }
        });
    }

    public int port() {
        return door.getLocalPort();
    }

    public void freeze() {
        frozen = true;
    }

    private void pass(Socket from, Socket to) {
        try (from; to) {
            var buffer = new byte[64 * 1024];
            for (int n; (n = from.getInputStream().read(buffer)) > 0; ) {
                if (frozen) {
                    end.await(60, TimeUnit.SECONDS);
                    return;
                }
                to.getOutputStream().write(buffer, 0, n);
            }
        } catch (IOException e) {
            // one side has hung up
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() throws IOException {
        end.countDown();
        door.close();
    }
}
