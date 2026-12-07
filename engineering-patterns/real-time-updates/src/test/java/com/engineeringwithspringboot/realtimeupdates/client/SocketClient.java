package com.engineeringwithspringboot.realtimeupdates.client;

import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import com.engineeringwithspringboot.realtimeupdates.messages.NewMessage;
import java.net.URI;
import java.net.http.WebSocket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;

/**
 * A browser {@code WebSocket} with the usual reconnect loop. It resumes with {@code ?after=cursor},
 * and follows a {@code 4307} close to the instance named in its reason (episode 7).
 * The JDK client answers the server's pings with pongs by itself, as browsers do.
 */
public final class SocketClient extends RoomClient {

    /** SocketEndpoint.MOVED: "this room lives elsewhere", with the owner's address as the reason. */
    static final int MOVED = 4307;

    private final ConcurrentMap<String, CompletableFuture<Long>> acks = new ConcurrentHashMap<>();
    private volatile WebSocket socket;
    private volatile CompletableFuture<Void> closed = new CompletableFuture<>();
    private volatile URI movedTo;
    private volatile boolean lastCloseWasMove;

    public SocketClient(Supplier<URI> base, String strategy, long roomId) {
        super(base, strategy, roomId);
    }

    @Override
    protected void connectOnce() {
        var target = movedTo;
        movedTo = null;
        var http = target != null ? target : base.get(); // after a MOVED close: go where we were sent, once
        var uri = URI.create("ws://%s:%d/rooms/%d/socket?strategy=%s&after=%d"
                .formatted(http.getHost(), http.getPort(), roomId, strategy, cursor.get()));
        var closed = new CompletableFuture<Void>();
        this.closed = closed;
        socket = Http.CLIENT.newWebSocketBuilder().buildAsync(uri, new WebSocket.Listener() {
            private final StringBuilder text = new StringBuilder();

            @Override
            public void onOpen(WebSocket webSocket) {
                socket = webSocket; // before connected(): buildAsync() may not have returned yet, and send() needs it
                connected();
                webSocket.request(1);
            }

            @Override
            public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                text.append(data);
                if (last) {
                    handle(Http.JSON.readTree(text.toString()));
                    text.setLength(0);
                }
                webSocket.request(1);
                return null;
            }

            @Override
            public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                lastCloseWasMove = statusCode == MOVED;
                if (lastCloseWasMove) movedTo = URI.create(reason);
                closed.complete(null);
                return null;
            }

            @Override
            public void onError(WebSocket webSocket, Throwable error) {
                closed.completeExceptionally(error);
            }
        }).join();
        closed.join();
        if (!lastCloseWasMove) serverEndedConnection(); // a redirect isn't a dropped connection
    }

    private void handle(JsonNode frame) {
        switch (frame.get("type").asString()) {
            case "message" -> deliver(Http.JSON.treeToValue(frame.get("message"), Message.class));
            case "ack" -> {
                var ack = acks.remove(frame.get("body").asString());
                if (ack != null) ack.complete(frame.get("seq").asLong());
            }
            default -> throw new IllegalStateException("unknown frame " + frame);
        }
    }

    /** Posts over the socket itself; completes with the seq the server acknowledged. */
    public CompletableFuture<Long> send(String author, String body) {
        var ack = new CompletableFuture<Long>();
        acks.put(body, ack);
        socket.sendText(Http.JSON.writeValueAsString(new NewMessage(author, body)), true);
        return ack;
    }

    @Override
    protected void abort() {
        var current = socket;
        if (current != null) current.abort();
        closed.complete(null); // abort() calls no listener method, so end the wait ourselves
    }
}
