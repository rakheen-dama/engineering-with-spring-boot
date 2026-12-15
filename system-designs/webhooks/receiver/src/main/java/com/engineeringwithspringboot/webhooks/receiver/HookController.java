package com.engineeringwithspringboot.webhooks.receiver;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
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
 * The customer's webhook URLs. A request is: answered as configured (the hook's rules), then verified, then
 * applied once. The challenge of the provider's handshake is echoed unless the hook refuses it.
 */
@RestController
class HookController {

    private final Hooks hooks;
    private final Verifier verifier;
    private final Effects effects;
    private final JsonMapper json;

    HookController(Hooks hooks, Verifier verifier, Effects effects, JsonMapper json) {
        this.hooks = hooks;
        this.verifier = verifier;
        this.effects = effects;
        this.json = json;
    }

    @PostMapping("/hooks/{name}")
    ResponseEntity<String> receive(@PathVariable String name, @RequestHeader HttpHeaders headers,
                                   @RequestBody byte[] body) throws InterruptedException {
        var hook = hooks.get(name);
        hook.entered();
        int status = 500;
        String verdict = "error";
        String type = null;
        try {
            JsonNode event = json.readTree(body);
            type = event.path("type").asString(null);
            if ("endpoint.verification".equals(type)) {
                status = hook.settings().refuses() ? 400 : 200;
                verdict = hook.settings().refuses() ? "challenge refused" : "challenge echoed";
                return status == 200
                        ? ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                                .body(json.writeValueAsString(Map.of("challenge", event.path("challenge").asString())))
                        : ResponseEntity.badRequest().build();
            }
            var rule = hook.ruleFor(type);
            if (rule != null && rule.action().equals("hold")) {
                hook.hold();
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
            verdict = verifier.verify(headers, body, hook.settings().secrets());
            if (!verdict.equals("valid")) {
                status = 401;
                return ResponseEntity.status(status).body(verdict);
            }
            verdict = effects.apply(name, headers.getFirst("webhook-id"), event);
            status = 200;
            return ResponseEntity.ok(verdict);
        } finally {
            hook.left(new Hook.Received(Instant.now(), type, interesting(headers), new String(body, UTF_8), status,
                    verdict));
        }
    }

    private static Map<String, String> interesting(HttpHeaders headers) {
        var kept = new TreeMap<String, String>();
        for (var name : new String[] {"webhook-id", "webhook-timestamp", "webhook-signature", "x-webhook-signature"}) {
            var value = headers.getFirst(name);
            if (value != null) {
                kept.put(name, value);
            }
        }
        return kept;
    }
}
