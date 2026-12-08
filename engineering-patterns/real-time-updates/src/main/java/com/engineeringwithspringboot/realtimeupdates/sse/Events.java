package com.engineeringwithspringboot.realtimeupdates.sse;

import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** One SSE event per message: {@code id: <seq>} then {@code data: <json>}. The id is what a reconnecting browser sends back as Last-Event-ID. */
final class Events {

    /**
     * The first thing on every stream: {@code retry: 1000} tells the browser how long to wait
     * before reconnecting, and writing it flushes the response headers, so the client knows the
     * stream is open even if the room is quiet.
     */
    static SseEmitter open(long timeoutMillis) {
        var emitter = new SseEmitter(timeoutMillis);
        try {
            emitter.send(SseEmitter.event().reconnectTime(1000));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        emitter.onTimeout(emitter::complete);
        return emitter;
    }

    static void send(SseEmitter emitter, Message message) {
        try {
            emitter.send(SseEmitter.event().id(Long.toString(message.seq())).data(message, MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            throw new UncheckedIOException(e); // the client is gone; the fan-out drops this listener
        }
    }

    private Events() {
    }
}
