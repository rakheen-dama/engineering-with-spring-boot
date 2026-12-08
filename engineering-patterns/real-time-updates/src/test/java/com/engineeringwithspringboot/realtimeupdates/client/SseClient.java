package com.engineeringwithspringboot.realtimeupdates.client;

import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

/**
 * What a browser's {@code EventSource} does: open the stream, read {@code id:}/{@code data:}
 * events, and when the stream ends, reconnect with {@code Last-Event-ID} set to the last id seen.
 */
public final class SseClient extends RoomClient {

    private final String user;
    private volatile InputStream body;

    public SseClient(Supplier<URI> base, String strategy, long roomId, String user) {
        super(base, strategy, roomId);
        this.user = user;
    }

    @Override
    protected void connectOnce() throws Exception {
        var uri = base.get().resolve("/rooms/%d/stream?strategy=%s&user=%s".formatted(roomId, strategy, user));
        var request = HttpRequest.newBuilder(uri)
                .header("Accept", "text/event-stream")
                .header("Last-Event-ID", Long.toString(cursor.get()))
                .GET()
                .build();
        var response = Http.CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream());
        body = response.body();
        if (response.statusCode() != 200) {
            body.close();
            throw new IllegalStateException("stream answered " + response.statusCode());
        }
        connected();
        try (var reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
            var data = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("data:")) {
                    data.append(line.substring(5).strip());
                } else if (line.isEmpty() && !data.isEmpty()) {
                    deliver(Http.JSON.readValue(data.toString(), Message.class));
                    data.setLength(0);
                }
            }
        }
        serverEndedConnection();
    }

    @Override
    protected void abort() {
        var stream = body;
        if (stream != null) {
            try {
                stream.close();
            } catch (Exception ignored) {
                // already gone
            }
        }
    }
}
