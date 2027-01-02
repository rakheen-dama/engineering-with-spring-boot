package com.engineeringwithspringboot.showcase.instagram.post.support;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Stands in front of a server and holds back what it says first on each connection, or says nothing at all: a handshake that takes its time. */
public final class Slowly implements AutoCloseable {

    private final ServerSocket door = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    private final List<Socket> open = new CopyOnWriteArrayList<>();

    /** @param first before the first answer; null: accepts, and never answers */
    public Slowly(int server, Duration first) throws IOException {
        Thread.startVirtualThread(() -> {
            while (!door.isClosed()) {
                try {
                    var caller = door.accept();
                    open.add(caller);
                    if (first != null) {
                        var behind = new Socket(InetAddress.getLoopbackAddress(), server);
                        open.add(behind);
                        pass(caller, behind, Duration.ZERO);
                        pass(behind, caller, first);
                    }
                } catch (IOException closed) {
                    // the next one, or the end
                }
            }
        });
    }

    private static void pass(Socket from, Socket to, Duration first) {
        Thread.startVirtualThread(() -> {
            try (from; to) {
                var bytes = new byte[8192];
                int n = from.getInputStream().read(bytes);
                Thread.sleep(first);
                for (; n >= 0; n = from.getInputStream().read(bytes)) {
                    to.getOutputStream().write(bytes, 0, n);
                }
            } catch (IOException | InterruptedException closed) {
                // one side has gone: both are closed
            }
        });
    }

    public String address() {
        return "127.0.0.1:" + door.getLocalPort();
    }

    @Override
    public void close() throws IOException {
        door.close();
        for (var socket : open) {
            socket.close();
        }
    }
}
