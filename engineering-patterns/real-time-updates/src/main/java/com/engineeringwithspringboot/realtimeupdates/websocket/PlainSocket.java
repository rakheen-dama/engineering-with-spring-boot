package com.engineeringwithspringboot.realtimeupdates.websocket;

import com.engineeringwithspringboot.realtimeupdates.fanout.Fanout;
import com.engineeringwithspringboot.realtimeupdates.messages.MessageStore;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Episode 5, broken on purpose. A WebSocket that resumes correctly and lets the client post over
 * the same connection, and trusts the connection to say when it is over.
 *
 * <p>Why it breaks: a connection can die without telling anyone. A phone goes into a tunnel, a NAT
 * box forgets the mapping, a laptop sleeps: no FIN, no close frame. TCP will not notice for a long
 * time (minutes to hours), and nothing is ever read from that socket, so the server keeps the
 * zombie registered, fans every message out to it, and counts it as online.
 */
@Component("websocket-naive")
class PlainSocket extends SocketDelivery {

    PlainSocket(MessageStore store, Fanout fanout, JsonMapper json) {
        super(store, fanout, json);
    }
}
