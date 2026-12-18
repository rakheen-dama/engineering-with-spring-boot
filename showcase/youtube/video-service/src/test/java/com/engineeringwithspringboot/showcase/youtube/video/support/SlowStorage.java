package com.engineeringwithspringboot.showcase.youtube.video.support;

import static java.nio.charset.StandardCharsets.ISO_8859_1;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/** In front of the real storage: passes everything on, but holds what the test names until it lets go. */
public final class SlowStorage implements AutoCloseable {

    private final ServerSocket door;
    private final URI storage = URI.create(StorageServer.url());
    private final AtomicInteger held = new AtomicInteger();
    private volatile Pattern what;
    private volatile CountDownLatch gate = new CountDownLatch(0);

    public SlowStorage() {
        try {
            door = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Thread.ofVirtual().start(() -> {
            while (!door.isClosed()) {
                try {
                    var client = door.accept();
                    var server = new Socket(storage.getHost(), storage.getPort());
                    Thread.ofVirtual().start(() -> pass(client, server, true));
                    Thread.ofVirtual().start(() -> pass(server, client, false));
                } catch (IOException e) {
                    // closed
                }
            }
        });
    }

    public String url() {
        return "http://127.0.0.1:" + door.getLocalPort();
    }

    /** {@code query}: how the request's query begins, e.g. {@code uploadId=} for "put the file together". */
    public void hold(String query) {
        held.set(0);
        what = Pattern.compile("POST /clips/uploads/[0-9a-f-]+\\?" + query);
        gate = new CountDownLatch(1);
    }

    public void letGo() {
        gate.countDown();
    }

    /** How many requests were held. */
    public int held() {
        return held.get();
    }

    private void pass(Socket from, Socket to, boolean requests) {
        try (from; to) {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            var buffer = new byte[64 * 1024];
            for (int n; (n = in.read(buffer)) > 0; ) {
                if (requests && gate.getCount() > 0 && what.matcher(new String(buffer, 0, n, ISO_8859_1)).lookingAt()) {
                    held.incrementAndGet();
                    gate.await(60, TimeUnit.SECONDS);
                }
                out.write(buffer, 0, n);
                out.flush();
            }
        } catch (IOException e) {
            // one side has hung up
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() throws IOException {
        letGo();
        door.close();
    }
}
