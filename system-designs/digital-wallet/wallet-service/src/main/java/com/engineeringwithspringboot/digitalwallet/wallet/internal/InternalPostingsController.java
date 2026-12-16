package com.engineeringwithspringboot.digitalwallet.wallet.internal;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Internal (not routed by the gateway): funding-service's postings. 201 new, 200 a replay of the same key. */
@RestController
class InternalPostingsController {

    private final InternalPostings postings;

    InternalPostingsController(InternalPostings postings) {
        this.postings = postings;
    }

    @PostMapping("/internal/postings")
    ResponseEntity<InternalPostings.Result> post(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                 @RequestBody InternalPostings.Request request) {
        var result = postings.post(request, key);
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED).body(result);
    }
}
