package com.engineeringwithspringboot.realtimeupdates.delivery;

import com.engineeringwithspringboot.realtimeupdates.fanout.Fanout;
import com.engineeringwithspringboot.realtimeupdates.fanout.LocalSubscribers;
import java.io.IOException;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PongMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * {@code ws://host/rooms/{id}/socket?strategy=websocket&after=n}: hands each WebSocket event to the
 * strategy named in the URL. Plain WebSocket frames, no STOMP: the connection handling is the lesson.
 *
 * <p>Episode 7: a socket opened on an instance that doesn't own the room can't be redirected the
 * way a stream is. RFC 6455 allows a client to follow a 3xx during the handshake but doesn't require
 * it, and browsers fail the connection on anything but 101. So the socket is accepted and closed at once with
 * {@link #MOVED} and the owner's address (an HTTP origin) as the reason; the client builds
 * {@code ws://<owner>/rooms/{id}/socket?strategy=…&after=<cursor>} from it and reconnects there. (A real
 * deployment would put a public route in the reason, not an instance's own address.)
 */
@Component
class SocketEndpoint extends AbstractWebSocketHandler {

    private static final String DELIVERY = "delivery";

    /** Close code for "this room lives on another instance": 4000-4999 is for applications (RFC 6455 §7.4.2). */
    public static final int MOVED = 4307;

    private final Deliveries deliveries;
    private final LocalSubscribers local;
    private final Fanout fanout;

    SocketEndpoint(Deliveries deliveries, LocalSubscribers local, Fanout fanout) {
        this.deliveries = deliveries;
        this.local = local;
        this.fanout = fanout;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        if (local.draining()) {
            session.close(CloseStatus.SERVICE_RESTARTED); // shutting down: reconnect elsewhere
            return;
        }
        var uri = UriComponentsBuilder.fromUri(session.getUri()).build();
        MultiValueMap<String, String> query = uri.getQueryParams();
        long roomId = Long.parseLong(uri.getPathSegments().get(1));
        long after = Long.parseLong(query.getOrDefault("after", java.util.List.of("0")).getFirst());
        var owner = fanout.ownerElsewhere(roomId);
        if (owner.isPresent()) {
            session.close(new CloseStatus(MOVED, owner.get().toString()));
            return;
        }
        var socket = deliveries.get(query.getFirst("strategy"), Socket.class);
        session.getAttributes().put(DELIVERY, socket);
        socket.opened(session, roomId, after);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        socket(session).received(session, message.getPayload());
    }

    @Override
    protected void handlePongMessage(WebSocketSession session, PongMessage message) {
        socket(session).ponged(session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        if (session.getAttributes().get(DELIVERY) instanceof Socket socket) socket.closed(session);
    }

    private static Socket socket(WebSocketSession session) {
        return (Socket) session.getAttributes().get(DELIVERY);
    }

    @Configuration
    @EnableWebSocket
    static class Registration implements WebSocketConfigurer {

        private final SocketEndpoint endpoint;

        Registration(SocketEndpoint endpoint) {
            this.endpoint = endpoint;
        }

        @Override
        public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
            registry.addHandler(endpoint, "/rooms/*/socket").setAllowedOrigins("*");
        }
    }
}
