package com.engineeringwithspringboot.showcase.instagram.processing.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Stands in front of a server. While it is shut, the server isn't there: connections end, and new ones are refused. */
public final class Gate {

    private final int target;
    private final int port;
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private ServerSocket server;

    public Gate(int target) {
        this.target = target;
        this.server = listen(0);
        this.port = server.getLocalPort();
    }

    public int port() {
        return port;
    }

    public synchronized void shut() {
        close(server);
        open.forEach(Gate::close);
        open.clear();
    }

    public synchronized void open() {
        if (server.isClosed()) {
            server = listen(port);
        }
    }

    private ServerSocket listen(int onPort) {
        try {
            var listening = new ServerSocket();
            listening.setReuseAddress(true);
            listening.bind(new java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), onPort), 200);
            Thread.ofVirtual().start(() -> accept(listening));
            return listening;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void accept(ServerSocket listening) {
        while (true) {
            Socket in = null;
            try {
                in = listening.accept();
                open.add(in);
                var out = new Socket(InetAddress.getLoopbackAddress(), target);
                open.add(out);
                if (listening.isClosed()) {
                    close(in);
                    close(out);
                    return;
                }
                pipe(in, out);
                pipe(out, in);
            } catch (IOException e) {
                if (in != null) {                 // the server behind it isn't there
                    open.remove(in);
                    close(in);
                }
                if (listening.isClosed()) {
                    return;
                }
            }
        }
    }

    private void pipe(Socket from, Socket to) {
        Thread.ofVirtual().start(() -> {
            try (from; to) {
                from.getInputStream().transferTo(to.getOutputStream());
            } catch (IOException e) {
                // one side went
            } finally {
                open.remove(from);
                open.remove(to);
            }
        });
    }

    private static void close(java.io.Closeable socket) {
        try {
            socket.close();
        } catch (IOException e) {
            // it is gone either way
        }
    }
}
