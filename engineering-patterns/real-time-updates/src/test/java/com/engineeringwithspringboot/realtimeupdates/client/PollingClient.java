package com.engineeringwithspringboot.realtimeupdates.client;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.function.Supplier;

/**
 * {@code setInterval(poll, interval)}: ask for everything after the cursor, wait, ask again.
 * With {@code interval = 0} it is a long-polling client: the server does the waiting.
 */
public final class PollingClient extends RoomClient {

    private final Duration interval;

    public PollingClient(Supplier<URI> base, String strategy, long roomId, Duration interval) {
        super(base, strategy, roomId);
        this.interval = interval;
    }

    @Override
    protected void connectOnce() throws Exception {
        boolean longPoll = interval.isZero();
        if (longPoll) connected(); // the request is the connection: the server holds it until there is news
        var uri = base.get().resolve("/rooms/%d/messages?strategy=%s&after=%d".formatted(roomId, strategy, cursor.get()));
        var response = Http.CLIENT.send(HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IllegalStateException(response.statusCode() + ": " + response.body());
        connected();
        Http.messages(response.body()).forEach(this::deliver);
        if (!longPoll) Thread.sleep(interval);
    }

    @Override
    protected void abort() {
        // Interrupting the loop's thread cancels an in-flight request.
    }
}
