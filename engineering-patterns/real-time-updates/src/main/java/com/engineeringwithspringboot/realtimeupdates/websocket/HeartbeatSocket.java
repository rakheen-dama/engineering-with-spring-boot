package com.engineeringwithspringboot.realtimeupdates.websocket;

import com.engineeringwithspringboot.realtimeupdates.RealTimeProperties;
import com.engineeringwithspringboot.realtimeupdates.fanout.Fanout;
import com.engineeringwithspringboot.realtimeupdates.messages.MessageStore;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

/**
 * Episode 5. The same socket, plus a heartbeat: every {@code realtime.heartbeat.interval} the
 * server sends a WebSocket ping, which every client answers with a pong by protocol (browsers do
 * it for you). A connection silent for longer than {@code realtime.heartbeat.timeout} is a zombie:
 * stop sending to it and close it.
 *
 * <p>What it costs: one tiny frame each way per interval per connection, and a dead client is
 * noticed after up to {@code timeout}, not instantly. Pick the interval below the shortest idle
 * timeout of anything in between (load balancers often drop idle connections after 60 s).
 */
@Component("websocket")
class HeartbeatSocket extends SocketDelivery {

    private final Map<String, Long> lastHeardNanos = new ConcurrentHashMap<>();
    private final long timeoutNanos;

    HeartbeatSocket(MessageStore store, Fanout fanout, JsonMapper json, TaskScheduler scheduler, RealTimeProperties properties) {
        super(store, fanout, json);
        this.timeoutNanos = properties.heartbeat().timeout().toNanos();
        scheduler.scheduleAtFixedRate(this::heartbeat, properties.heartbeat().interval());
    }

    @Override
    public void opened(WebSocketSession session, long roomId, long after) {
        lastHeardNanos.put(session.getId(), System.nanoTime());
        super.opened(session, roomId, after);
    }

    @Override
    public void ponged(WebSocketSession session) {
        lastHeardNanos.put(session.getId(), System.nanoTime());
    }

    @Override
    public void received(WebSocketSession session, String text) {
        lastHeardNanos.put(session.getId(), System.nanoTime());
        super.received(session, text);
    }

    @Override
    protected void forget(String sessionId) {
        lastHeardNanos.remove(sessionId);
        super.forget(sessionId);
    }

    private void heartbeat() {
        long now = System.nanoTime();
        for (var connection : connections()) {
            var session = connection.session();
            long silentFor = now - lastHeardNanos.getOrDefault(session.getId(), now);
            if (silentFor > timeoutNanos) {
                forget(session.getId());
                close(session, CloseStatus.SESSION_NOT_RELIABLE);
                continue;
            }
            try {
                session.sendMessage(new PingMessage(ByteBuffer.allocate(0)));
            } catch (IOException | RuntimeException e) {
                forget(session.getId());
            }
        }
    }
}
