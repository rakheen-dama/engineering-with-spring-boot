package com.engineeringwithspringboot.showcase.uber.ride.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** A connection to something, through here: while it is frozen nothing gets through, and nobody hangs up either. */
public final class Wire implements AutoCloseable {

    private final ServerSocket door;
    private volatile CountDownLatch open = new CountDownLatch(0);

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
        open = new CountDownLatch(1);
    }

    /** What was on its way arrives now. */
    public void goOn() {
        open.countDown();
    }

    private void pass(Socket from, Socket to) {
        try (from; to) {
            var buffer = new byte[64 * 1024];
            for (int n; (n = from.getInputStream().read(buffer)) > 0; ) {
                if (!open.await(60, TimeUnit.SECONDS)) {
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
        goOn();
        door.close();
    }
}
