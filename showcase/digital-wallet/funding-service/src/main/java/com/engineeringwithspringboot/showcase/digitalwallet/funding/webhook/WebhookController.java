package com.engineeringwithspringboot.showcase.digitalwallet.funding.webhook;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.FundingProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.InvalidInput;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused.Code;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.Operation;
import java.time.Instant;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Where the payment network reports, through the gateway. Nothing is read from a body whose signature doesn't hold. */
@RestController
class WebhookController {

    private static final Pattern TEXT = Pattern.compile("[!-~]{1,64}");

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Event(String id, String type, Data data) {

        @JsonIgnoreProperties(ignoreUnknown = true)
        record Data(Subject object) {
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        record Subject(String reference) {
        }

        boolean readable() {
            return text(id) && text(type) && data != null && data.object() != null && text(data.object().reference());
        }

        private static boolean text(String value) {
            return value != null && TEXT.matcher(value).matches();
        }
    }

    private final Signature signature;
    private final NetworkEvents events;
    private final JsonMapper json;

    WebhookController(FundingProperties properties, NetworkEvents events, JsonMapper json) {
        this.signature = new Signature(properties.webhook());
        this.events = events;
        this.json = json;
    }

    @Operation(summary = "The payment network's events")
    @PostMapping("/webhooks/payments")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void event(@RequestHeader(name = "Network-Signature", required = false) String header,
               @RequestBody(required = false) byte[] body) {
        var sent = body == null ? new byte[0] : body;
        if (!signature.valid(header, sent, Instant.now())) {
            throw new Refused(Code.SIGNATURE_INVALID, "the signature doesn't match, or is too old");
        }
        var event = read(sent);
        events.received(event.id(), event.type(), event.data().object().reference());
    }

    private Event read(byte[] body) {
        try {
            var event = json.readValue(body, Event.class);
            if (event != null && event.readable()) {
                return event;
            }
        } catch (JacksonException e) {
            // answered below: the message would quote the body
        }
        throw new InvalidInput("body", "is not an event of the payment network");
    }
}
