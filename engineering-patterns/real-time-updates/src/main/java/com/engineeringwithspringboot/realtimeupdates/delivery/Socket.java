package com.engineeringwithspringboot.realtimeupdates.delivery;

import org.springframework.web.socket.WebSocketSession;

/** Episode 5: a WebSocket per client; messages flow both ways over it. */
public interface Socket extends Delivery {

    void opened(WebSocketSession session, long roomId, long after);

    void received(WebSocketSession session, String text);

    default void ponged(WebSocketSession session) {
    }

    void closed(WebSocketSession session);
}
