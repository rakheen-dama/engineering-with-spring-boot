package com.engineeringwithspringboot.apidesign.support;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntSupplier;

/**
 * A TCP pass-through that counts every byte in each direction: what a call really costs on the wire, headers,
 * framing and all. The upstream port is asked for on each new connection, so it may be one known only after the
 * app has started.
 */
public class ByteProxy implements AutoCloseable {

    private final ServerSocket server;
    private final IntSupplier upstreamPort;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicLong sent = new AtomicLong();
    private final AtomicLong received = new AtomicLong();
    private final AtomicLong connections = new AtomicLong();

    public ByteProxy(IntSupplier upstreamPort) {
        this.upstreamPort = upstreamPort;
        try {
            this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        threads.submit(this::accept);
    }

    public int port() {
        return server.getLocalPort();
    }

    /** Bytes from client to server plus server to client since the last {@link #reset()}. */
    public long bytes() {
        return sent.get() + received.get();
    }

    public long sent() {
        return sent.get();
    }

    public long received() {
        return received.get();
    }

    public long connections() {
        return connections.get();
    }

    public void reset() {
        sent.set(0);
        received.set(0);
        connections.set(0);
    }

    private void accept() {
        while (!server.isClosed()) {
            try {
                var client = server.accept();
                var upstream = new Socket(InetAddress.getLoopbackAddress(), upstreamPort.getAsInt());
                client.setTcpNoDelay(true);
                upstream.setTcpNoDelay(true);
                connections.incrementAndGet();
                threads.submit(() -> pump(client, upstream, sent));
                threads.submit(() -> pump(upstream, client, received));
            } catch (IOException e) {
                if (!server.isClosed()) e.printStackTrace();
            }
        }
    }

    private static void pump(Socket from, Socket to, AtomicLong counter) {
        try (InputStream in = from.getInputStream()) {
            OutputStream out = to.getOutputStream();
            var buffer = new byte[16 * 1024];
            int n;
            while ((n = in.read(buffer)) >= 0) {
                out.write(buffer, 0, n);
                out.flush();
                counter.addAndGet(n);
            }
            to.shutdownOutput();
        } catch (IOException ignored) {
            // the other side closed: the connection is over
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
        threads.shutdownNow();
    }
}
