package com.engineeringwithspringboot.realtimeupdates.websocket;

import com.engineeringwithspringboot.realtimeupdates.delivery.SeqCursor;
import com.engineeringwithspringboot.realtimeupdates.delivery.Socket;
import com.engineeringwithspringboot.realtimeupdates.fanout.Fanout;
import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import com.engineeringwithspringboot.realtimeupdates.messages.MessageStore;
import com.engineeringwithspringboot.realtimeupdates.messages.NewMessage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import tools.jackson.databind.json.JsonMapper;

/**
 * What both WebSocket strategies share. On open: subscribe, then replay after the client's
 * cursor ({@code ?after=}). Each frame the client sends is a new message: we store it and answer
 * with an ack carrying its seq. Each message in the room goes out as a {@code "message"} frame.
 *
 * <p>Writes to a WebSocket session must not overlap, and the fan-out sends from many threads, so
 * each session is wrapped in a {@link ConcurrentWebSocketSessionDecorator}. It also caps how long
 * a send may block and how much may queue for one slow client (then the session is closed).
 */
abstract class SocketDelivery implements Socket {

    protected record Connection(WebSocketSession session, Fanout.Subscription subscription) {
    }

    private final MessageStore store;
    private final Fanout fanout;
    private final JsonMapper json;
    private final Map<String, Connection> connections = new ConcurrentHashMap<>();

    SocketDelivery(MessageStore store, Fanout fanout, JsonMapper json) {
        this.store = store;
        this.fanout = fanout;
        this.json = json;
    }

    @Override
    public Message post(long roomId, NewMessage message) {
        return store.append(roomId, message);
    }

    @Override
    public void opened(WebSocketSession raw, long roomId, long after) {
        var session = new ConcurrentWebSocketSessionDecorator(raw, 5_000, 256 * 1024);
        var cursor = new SeqCursor(roomId, after, store, message -> send(session, Map.of("type", "message", "message", message)));
        var subscription = fanout.subscribe(roomId, new Fanout.Listener() {
            @Override
            public void onMessage(Message message) {
                cursor.offer(message);
            }

            @Override
            public void onEvicted() {
                close(session, CloseStatus.SERVICE_RESTARTED); // the client reconnects and resumes
            }
        });
        connections.put(raw.getId(), new Connection(session, subscription));
        cursor.catchUp();
    }

    @Override
    public void received(WebSocketSession raw, String text) {
        var connection = connections.get(raw.getId());
        long roomId = Long.parseLong(raw.getUri().getPath().split("/")[2]);
        var message = store.append(roomId, json.readValue(text, NewMessage.class));
        send(connection.session(), Map.of("type", "ack", "seq", message.seq(), "body", message.body()));
    }

    @Override
    public void closed(WebSocketSession raw) {
        forget(raw.getId());
    }

    /** Stops sending to a connection, whether or not its socket has noticed it is dead. */
    protected void forget(String sessionId) {
        var connection = connections.remove(sessionId);
        if (connection != null) connection.subscription().close();
    }

    protected Collection<Connection> connections() {
        return connections.values();
    }

    protected static void close(WebSocketSession session, CloseStatus status) {
        try {
            session.close(status);
        } catch (IOException ignored) {
            // it is gone either way
        }
    }

    private void send(WebSocketSession session, Map<String, Object> frame) {
        try {
            session.sendMessage(new TextMessage(json.writeValueAsString(frame)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
