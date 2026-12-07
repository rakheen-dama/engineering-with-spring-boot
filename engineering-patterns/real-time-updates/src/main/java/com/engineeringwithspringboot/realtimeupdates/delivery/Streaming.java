package com.engineeringwithspringboot.realtimeupdates.delivery;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Episode 4: one long HTTP response, one event per message (Server-Sent Events). */
public interface Streaming extends Delivery {

    /**
     * @param lastEventId the {@code Last-Event-ID} header: the last seq this client received
     * @param user        who is connecting, for presence (episode 7); may be blank
     */
    SseEmitter open(long roomId, long lastEventId, String user);
}
