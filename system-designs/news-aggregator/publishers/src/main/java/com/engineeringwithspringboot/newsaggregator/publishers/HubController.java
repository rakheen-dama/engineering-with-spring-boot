package com.engineeringwithspringboot.newsaggregator.publishers;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The hub's subscription endpoint (WebSub 5.1): form-encoded, answered 202, verified asynchronously. */
@RestController
class HubController {

    private final Hub hub;

    HubController(Hub hub) {
        this.hub = hub;
    }

    @PostMapping(value = "/hub", consumes = "application/x-www-form-urlencoded")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void subscribe(@RequestParam("hub.mode") String mode, @RequestParam("hub.callback") String callback,
                   @RequestParam("hub.topic") String topic,
                   @RequestParam(value = "hub.lease_seconds", required = false) Long leaseSeconds,
                   @RequestParam(value = "hub.secret", required = false) String secret) {
        if (!mode.equals("subscribe") && !mode.equals("unsubscribe")) {
            throw new IllegalArgumentException("hub.mode must be subscribe or unsubscribe, not " + mode);
        }
        hub.request(mode, callback, topic, leaseSeconds, secret);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
