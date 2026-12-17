package com.engineeringwithspringboot.showcase.webhooks.merchant;

import static java.nio.charset.StandardCharsets.UTF_8;

import jakarta.validation.constraints.Pattern;
import java.util.Map;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The merchant's webhook URLs ({@code /hooks/{name}}), called by the platform. The challenge of the platform's
 * handshake is echoed unless the hook refuses it. A webhook is: verified, then handled as the hook's rules say (fail,
 * hold), then applied once. Every request is logged with its verdict.
 */
@RestController
class HookController {

    private static final Logger log = LoggerFactory.getLogger(HookController.class);

    private final Hooks hooks;
    private final Verifier verifier;
    private final Effects effects;
    private final Received received;
    private final MerchantProperties properties;
    private final JsonMapper json;

    HookController(Hooks hooks, Verifier verifier, Effects effects, Received received, MerchantProperties properties,
                   JsonMapper json) {
        this.hooks = hooks;
        this.verifier = verifier;
        this.effects = effects;
        this.received = received;
        this.properties = properties;
        this.json = json;
    }

    @PostMapping("/hooks/{name}")
    ResponseEntity<String> receive(@PathVariable @Pattern(regexp = Hooks.NAME) String name,
                                   @RequestHeader HttpHeaders headers, @RequestBody byte[] body)
            throws InterruptedException {
        int status = 500;
        String verdict = "error";
        String type = null;
        var webhookId = headers.getFirst("webhook-id");
        try {
            JsonNode event;
            try {
                event = json.readTree(body);
            } catch (RuntimeException e) {
                status = 400;
                verdict = "not JSON";
                return ResponseEntity.badRequest().body(verdict);
            }
            type = event.path("type").asString(null);
            if ("endpoint.verification".equals(type)) {
                if (hooks.refusesChallenge(name)) {
                    status = 400;
                    verdict = "challenge refused";
                    return ResponseEntity.badRequest().build();
                }
                status = 200;
                verdict = "challenge echoed";
                return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                        .body(json.writeValueAsString(Map.of("challenge", event.path("challenge").asString())));
            }
            // Verified before any rule: a request that isn't a signed delivery can't use up a rule meant for the
            // platform's deliveries (review of #63).
            verdict = verifier.verify(headers, body, hooks.secrets(name));
            if (!verdict.equals("valid")) {
                status = 401;
                return ResponseEntity.status(status).body(verdict);
            }
            var rule = hooks.ruleFor(name, type).orElse(null);
            if (rule != null && rule.action().equals("hold")) {
                hooks.hold(name, type, webhookId, properties.holdTimeout());
            }
            if (rule != null && rule.status() != null) {
                status = rule.status();
                verdict = "failed on purpose";
                var response = ResponseEntity.status(status);
                if (rule.retryAfter() != null) {
                    response.header(HttpHeaders.RETRY_AFTER, rule.retryAfter().toString());
                }
                return response.body("failing on purpose");
            }
            verdict = effects.apply(name, webhookId, event);
            status = 200;
            return ResponseEntity.ok(verdict);
        } finally {
            try {
                received.log(name, type, webhookId, webhookHeaders(headers), new String(body, UTF_8), status, verdict);
            } catch (RuntimeException e) {
                // The answer is already decided (and its effect committed): the request list misses this entry, the
                // sender still gets its answer (review of #63).
                log.error("hook {}: could not record request {} in the request list", name, webhookId, e);
            }
            if (status / 100 == 2) {
                log.info("hook {}: {} {} -> {} ({})", name, type, webhookId, status, verdict);
            } else {
                log.warn("hook {}: {} {} -> {} ({})", name, type, webhookId, status, verdict);
            }
        }
    }

    private static Map<String, String> webhookHeaders(HttpHeaders headers) {
        var kept = new TreeMap<String, String>();
        for (var name : new String[] {"webhook-id", "webhook-timestamp", "webhook-signature"}) {
            var value = headers.getFirst(name);
            if (value != null) {
                kept.put(name, value);
            }
        }
        return kept;
    }
}
