package com.engineeringwithspringboot.newsfeed.systemtests.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/** Passes connections on to a service, and on request stops moving any byte, in either direction. */
final class FreezableProxy implements AutoCloseable {

    private final ServerSocket server;
    private final int target;
    private boolean frozen;

    FreezableProxy(int target) {
        this.target = target;
        try {
            this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Thread.ofVirtual().start(this::accept);
    }

    int port() {
        return server.getLocalPort();
    }

    synchronized void frozen(boolean frozen) {
        this.frozen = frozen;
        notifyAll();
    }

    private synchronized void waitUntilThawed() throws InterruptedException {
        while (frozen) {
            wait();
        }
    }

    private void accept() {
        while (!server.isClosed()) {
            try {
                var caller = server.accept();
                var service = new Socket(InetAddress.getLoopbackAddress(), target);
                Thread.ofVirtual().start(() -> pump(caller, service));
                Thread.ofVirtual().start(() -> pump(service, caller));
            } catch (IOException e) {
                // closed, or the service is down: the caller finds out
            }
        }
    }

    private void pump(Socket from, Socket to) {
        try (from; to) {
            var buffer = new byte[8192];
            for (int n; (n = from.getInputStream().read(buffer)) >= 0; ) {
                waitUntilThawed();
                to.getOutputStream().write(buffer, 0, n);
            }
        } catch (IOException e) {
            // the other side is gone
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        frozen(false);
        try {
            server.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
