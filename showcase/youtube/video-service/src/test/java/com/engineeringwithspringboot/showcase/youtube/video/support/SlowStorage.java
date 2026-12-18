package com.engineeringwithspringboot.showcase.youtube.video.support;

import static java.nio.charset.StandardCharsets.ISO_8859_1;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * In front of the real storage: passes everything on, but holds what the test names until it lets go, answers 503 about the
 * clips that it names, or lets an answer get lost.
 */
public final class SlowStorage implements AutoCloseable {

    private static final Pattern REQUEST = Pattern.compile("(GET|HEAD|PUT|POST|DELETE) [^\r\n]*");
    private static final Pattern CLIP = Pattern.compile("[A-Z]+ /clips/uploads/([0-9a-f-]{36})");

    private final ServerSocket door;
    private final URI storage = URI.create(StorageServer.url());
    private final AtomicInteger held = new AtomicInteger();
    private volatile Pattern what;
    private volatile Predicate<String> failing = clip -> false;
    private final Set<String> failed = ConcurrentHashMap.newKeySet();
    private final AtomicReference<Pattern> losing = new AtomicReference<>();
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
                    var answerIsLost = new AtomicBoolean();
                    Thread.ofVirtual().start(() -> requests(client, server, answerIsLost));
                    Thread.ofVirtual().start(() -> answers(server, client, answerIsLost));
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
        what = post(query);
        gate = new CountDownLatch(1);
    }

    /** Storage does what the next such request says, and the connection breaks before its answer is through. */
    public void loseAnswer(String query) {
        losing.set(post(query));
    }

    private static Pattern post(String query) {
        return Pattern.compile("POST /clips/uploads/[0-9a-f-]+\\?" + query);
    }

    public void letGo() {
        gate.countDown();
    }

    public void fail(Predicate<String> clips) {
        failed.clear();
        failing = clips;
    }

    /** The clips that somebody asked about in vain. */
    public Set<String> failed() {
        return Set.copyOf(failed);
    }

    /** How many requests were held. */
    public int held() {
        return held.get();
    }

    private void requests(Socket client, Socket server, AtomicBoolean answerIsLost) {
        try (client; server) {
            var in = client.getInputStream();
            var out = server.getOutputStream();
            var buffer = new byte[64 * 1024];
            for (int n; (n = in.read(buffer)) > 0; ) {
                n = wholeFirstLine(in, buffer, n);
                var text = new String(buffer, 0, n, ISO_8859_1);
                var clip = CLIP.matcher(text);
                if (clip.lookingAt() && failing.test(clip.group(1))) {
                    failed.add(clip.group(1));
                    client.getOutputStream().write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            .getBytes(ISO_8859_1));
                    return;
                }
                var lost = losing.get();
                if (lost != null && lost.matcher(text).lookingAt() && losing.compareAndSet(lost, null)) {
                    answerIsLost.set(true);
                }
                if (gate.getCount() > 0 && what.matcher(text).lookingAt()) {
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

    /** A request may arrive in pieces: reads on until its first line is there. (The rest of a body doesn't begin like one.) */
    private static int wholeFirstLine(InputStream in, byte[] buffer, int n) throws IOException {
        while (n < buffer.length && REQUEST.matcher(new String(buffer, 0, n, ISO_8859_1)).matches()) {
            int more = in.read(buffer, n, buffer.length - n);
            if (more < 0) {
                break;
            }
            n += more;
        }
        return n;
    }

    private static void answers(Socket server, Socket client, AtomicBoolean lost) {
        try (server; client) {
            var in = server.getInputStream();
            var out = client.getOutputStream();
            var buffer = new byte[64 * 1024];
            for (int n; (n = in.read(buffer)) > 0 && !lost.get(); ) {
                out.write(buffer, 0, n);
                out.flush();
            }
        } catch (IOException e) {
            // one side has hung up
        }
    }

    @Override
    public void close() throws IOException {
        letGo();
        door.close();
    }
}
