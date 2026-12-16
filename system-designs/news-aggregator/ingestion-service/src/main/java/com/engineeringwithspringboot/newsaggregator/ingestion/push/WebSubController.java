package com.engineeringwithspringboot.newsaggregator.ingestion.push;

import java.io.IOException;
import java.io.InputStream;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The WebSub callback, reached through the gateway: verification (GET) and content distribution (POST). */
@RestController
class WebSubController {

    private final WebSub webSub;

    WebSubController(WebSub webSub) {
        this.webSub = webSub;
    }

    @GetMapping(value = "/websub/{publisherId}", produces = "text/plain")
    ResponseEntity<String> verify(@PathVariable String publisherId, @RequestParam("hub.mode") String mode,
                                  @RequestParam("hub.topic") String topic,
                                  @RequestParam("hub.challenge") String challenge,
                                  @RequestParam(value = "hub.lease_seconds", defaultValue = "0") long leaseSeconds) {
        var echo = webSub.verify(publisherId, mode, topic, challenge, leaseSeconds);
        return echo == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(echo);
    }

    /** A push is a feed document of new items; anything bigger than this is refused unread. */
    static final int MAX_PUSH_BYTES = 1_000_000;

    @PostMapping("/websub/{publisherId}")
    ResponseEntity<Void> receive(@PathVariable String publisherId, InputStream body,
                                 @RequestHeader(value = "X-Hub-Signature", required = false) String signature)
            throws IOException {
        var bytes = body.readNBytes(MAX_PUSH_BYTES + 1);
        if (bytes.length > MAX_PUSH_BYTES) {
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
        }
        webSub.receive(publisherId, bytes, signature);
        return ResponseEntity.status(HttpStatus.ACCEPTED).build();
    }
}
