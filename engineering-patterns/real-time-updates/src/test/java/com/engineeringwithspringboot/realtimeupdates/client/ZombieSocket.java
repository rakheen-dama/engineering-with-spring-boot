package com.engineeringwithspringboot.realtimeupdates.client;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A client that completes the WebSocket handshake and then goes silent: it never reads another
 * byte and never answers a ping, but its TCP connection stays open. From the server's side this
 * is exactly a phone that went into a tunnel. (A real client library would answer pings, so this
 * one speaks raw HTTP over a socket.)
 */
public final class ZombieSocket implements AutoCloseable {

    private final Socket socket;

    private ZombieSocket(Socket socket) {
        this.socket = socket;
    }

    public static ZombieSocket open(URI base, String strategy, long roomId) throws IOException {
        var socket = new Socket(base.getHost(), base.getPort());
        var key = new byte[16];
        ThreadLocalRandom.current().nextBytes(key);
        var handshake = """
                GET /rooms/%d/socket?strategy=%s&after=0 HTTP/1.1\r
                Host: %s:%d\r
                Upgrade: websocket\r
                Connection: Upgrade\r
                Sec-WebSocket-Key: %s\r
                Sec-WebSocket-Version: 13\r
                \r
                """.formatted(roomId, strategy, base.getHost(), base.getPort(), Base64.getEncoder().encodeToString(key));
        socket.getOutputStream().write(handshake.getBytes(StandardCharsets.US_ASCII));

        var head = new ByteArrayOutputStream();
        var in = socket.getInputStream();
        while (!head.toString(StandardCharsets.US_ASCII).endsWith("\r\n\r\n")) {
            int b = in.read();
            if (b < 0) throw new IOException("closed during handshake: " + head);
            head.write(b);
        }
        if (!head.toString(StandardCharsets.US_ASCII).startsWith("HTTP/1.1 101")) {
            socket.close();
            throw new IOException("no upgrade: " + head);
        }
        return new ZombieSocket(socket); // ...and from here on, silence
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
