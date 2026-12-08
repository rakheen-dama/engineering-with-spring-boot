package com.engineeringwithspringboot.realtimeupdates.delivery;

import com.engineeringwithspringboot.realtimeupdates.fanout.Fanout;
import com.engineeringwithspringboot.realtimeupdates.fanout.LocalSubscribers;
import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import com.engineeringwithspringboot.realtimeupdates.messages.NewMessage;
import com.engineeringwithspringboot.realtimeupdates.presence.Presence;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * The HTTP side of every strategy. The WebSocket side is {@link SocketEndpoint}.
 *
 * <pre>
 * POST /rooms/{id}/messages?strategy=…            post a message
 * GET  /rooms/{id}/messages?strategy=…&after=n    poll / long poll: messages after cursor n
 * GET  /rooms/{id}/stream?strategy=…              SSE (header Last-Event-ID: n to resume)
 * GET  /rooms/{id}/subscribers                    push connections this instance holds for the room
 * GET  /rooms/{id}/presence                       who is in the room (episode 7)
 * </pre>
 */
@RestController
@RequestMapping("/rooms/{roomId}")
class RoomController {

    private final Deliveries deliveries;
    private final Fanout fanout;
    private final LocalSubscribers local;
    private final Presence presence;

    RoomController(Deliveries deliveries, Fanout fanout, LocalSubscribers local, Presence presence) {
        this.deliveries = deliveries;
        this.fanout = fanout;
        this.local = local;
        this.presence = presence;
    }

    @PostMapping("/messages")
    ResponseEntity<Message> post(@PathVariable long roomId, @RequestParam String strategy, @RequestBody NewMessage message) {
        return ResponseEntity.status(HttpStatus.CREATED).body(deliveries.get(strategy).post(roomId, message));
    }

    /**
     * Polling answers now; long polling answers with a {@code DeferredResult} that completes later.
     * A long poll waits for a push, and in episode 7 only the room's owner gets pushes, so it is
     * redirected there like a stream. A plain poll reads Postgres and works on any instance.
     */
    @GetMapping("/messages")
    Object read(@PathVariable long roomId, @RequestParam String strategy, @RequestParam(defaultValue = "0") long after,
                HttpServletRequest request) {
        return switch (deliveries.get(strategy)) {
            case Polling polling -> polling.fetch(roomId, after);
            case LongPolling longPolling -> fanout.ownerElsewhere(roomId)
                    .<Object>map(owner -> redirect(owner, request))
                    .orElseGet(() -> longPolling.await(roomId, after));
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, strategy + " is not a polling strategy");
        };
    }

    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<SseEmitter> stream(@PathVariable long roomId, @RequestParam String strategy,
                                      @RequestHeader(name = "Last-Event-ID", defaultValue = "0") long lastEventId,
                                      @RequestParam(defaultValue = "") String user, HttpServletRequest request) {
        if (local.draining()) return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "1").build();
        var owner = fanout.ownerElsewhere(roomId);
        if (owner.isPresent()) return redirect(owner.get(), request);
        return ResponseEntity.ok(deliveries.get(strategy, Streaming.class).open(roomId, lastEventId, user));
    }

    @GetMapping("/subscribers")
    int subscribers(@PathVariable long roomId) {
        return local.count(roomId);
    }

    @GetMapping("/presence")
    ResponseEntity<Set<String>> presence(@PathVariable long roomId, HttpServletRequest request) {
        var owner = fanout.ownerElsewhere(roomId);
        if (owner.isPresent()) return redirect(owner.get(), request);
        return ResponseEntity.ok(presence.users(roomId));
    }

    /** Episode 7: "you're on the wrong server": the same path and query, on the room's owner. */
    private static <T> ResponseEntity<T> redirect(URI owner, HttpServletRequest request) {
        var location = UriComponentsBuilder.fromUri(owner)
                .path(request.getRequestURI())
                .query(request.getQueryString())
                .build(true)
                .toUri();
        return ResponseEntity.status(HttpStatus.TEMPORARY_REDIRECT).location(location).build();
    }
}
