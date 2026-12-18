package com.engineeringwithspringboot.showcase.paymentsystem.shop.web;

import com.engineeringwithspringboot.showcase.paymentsystem.shop.support.InvalidInput;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.webhooks.Webhooks;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** The shop's webhook receiver (contracts/events.md, "Webhooks"). */
@RestController
class WebhookController {

    private static final String SIGNATURE = "Copperbell-Signature";

    private final Webhooks webhooks;

    WebhookController(Webhooks webhooks) {
        this.webhooks = webhooks;
    }

    @PostMapping("/webhooks")
    ResponseEntity<Void> receive(@RequestHeader(value = SIGNATURE, required = false) String signature,
                                 @RequestBody(required = false) byte[] body) {
        int answer = webhooks.receive(signature, body == null ? new byte[0] : body);
        if (answer == 400) {
            throw new InvalidInput(SIGNATURE, "doesn't fit the body, or is too old");
        }
        return ResponseEntity.status(answer).build();
    }
}
