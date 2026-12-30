package com.engineeringwithspringboot.showcase.uber.matching.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** The connection to a server, at an address that it keeps. While it is cut nobody answers there, and what was open is lost. */
public final class Line implements AutoCloseable {

    private final int to;
    private final int port = Containers.freePort();
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private ServerSocket door;

    public Line(int to) {
        this.to = to;
        mend();
    }

    public int port() {
        return port;
    }

    public void mend() {
        try {
            var socket = new ServerSocket(port, 50, InetAddress.getLoopbackAddress());
            door = socket;
            Thread.ofVirtual().start(() -> {
                try {
                    while (true) {
                        var client = socket.accept();
                        var server = new Socket(InetAddress.getLoopbackAddress(), to);
                        open.add(client);
                        open.add(server);
                        Thread.ofVirtual().start(() -> pass(client, server));
                        Thread.ofVirtual().start(() -> pass(server, client));
                    }
                } catch (IOException e) {
                    // cut
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void cut() {
        try {
            door.close();
            for (var socket : open) {
                socket.close();
            }
            open.clear();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void pass(Socket from, Socket to) {
        try (from; to) {
            from.getInputStream().transferTo(to.getOutputStream());
        } catch (IOException e) {
            // cut
        }
    }

    @Override
    public void close() {
        cut();
    }
}
