package com.engineeringwithspringboot.showcase.paymentsystem.vault.web;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.VaultProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.cards.CardKeys;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.Refused;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.Refused.Code;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The card fields: a page for an iframe, its script and style, and the key it encrypts with. Only a configured shop's
 * page may embed them. The files aren't under {@code static/}, which every service of the end-to-end test would serve.
 */
@RestController
@RequestMapping("/v1/elements")
class ElementsController {

    private static final String ORIGIN = "https?://[a-z0-9.-]+(:[0-9]{1,5})?";     // it goes into a response header
    private static final String POLICY = "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self';"
            + " base-uri 'none'; form-action 'none'; frame-ancestors ";

    record CardKey(String keyId, CardKeys.Jwk jwk, long now) {
    }

    private final CardKeys keys;
    private final Set<String> shopOrigins;

    ElementsController(CardKeys keys, VaultProperties properties) {
        this.keys = keys;
        this.shopOrigins = Set.copyOf(properties.shopOrigins());
        shopOrigins.stream().filter(origin -> !origin.matches(ORIGIN)).findFirst().ifPresent(origin -> {
            throw new IllegalStateException("vault.shop-origins: not an origin like https://shop.example: " + origin);
        });
    }

    @GetMapping("/card.html")
    ResponseEntity<Resource> page(@RequestParam String pk, @RequestParam String parent) {
        if (!shopOrigins.contains(parent)) {
            throw new Refused(Code.PARENT_NOT_ALLOWED, "this page may not embed the card fields");
        }
        return ResponseEntity.ok().header("Content-Security-Policy", POLICY + parent)
                .header("Referrer-Policy", "no-referrer").header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8)).body(file("card.html"));
    }

    @GetMapping("/card.js")
    ResponseEntity<Resource> script() {
        return asset("card.js", "text/javascript");
    }

    @GetMapping("/card.css")
    ResponseEntity<Resource> style() {
        return asset("card.css", "text/css");
    }

    @GetMapping("/key")
    ResponseEntity<CardKey> key() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new CardKey(keys.publicKey().kid(), keys.publicKey(), Instant.now().getEpochSecond()));
    }

    private static ResponseEntity<Resource> asset(String name, String type) {
        return ResponseEntity.ok().header("X-Content-Type-Options", "nosniff").cacheControl(CacheControl.noCache())
                .contentType(new MediaType(MediaType.parseMediaType(type), StandardCharsets.UTF_8)).body(file(name));
    }

    private static Resource file(String name) {
        return new ClassPathResource("card-vault/elements/" + name);
    }
}
