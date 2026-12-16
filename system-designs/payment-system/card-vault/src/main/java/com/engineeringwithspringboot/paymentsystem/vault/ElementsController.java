package com.engineeringwithspringboot.paymentsystem.vault;

import java.io.IOException;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The card fields (the iframe and its script) and the public key they encrypt with. Public, no merchant key needed.
 * Served from {@code classpath:card-vault/elements}, not {@code static/}: the services share a classpath in
 * system-tests, and every context would serve every {@code static/} folder.
 */
@RestController
@RequestMapping("/v1/elements")
class ElementsController {

    private final FieldKeys keys;

    ElementsController(FieldKeys keys) {
        this.keys = keys;
    }

    @GetMapping("/card.html")
    ResponseEntity<byte[]> page() throws IOException {
        return file("card.html", MediaType.TEXT_HTML);
    }

    @GetMapping("/card.js")
    ResponseEntity<byte[]> script() throws IOException {
        return file("card.js", MediaType.valueOf("text/javascript"));
    }

    @GetMapping("/key")
    Map<String, Object> key() {
        return keys.publicJwk();
    }

    private static ResponseEntity<byte[]> file(String name, MediaType type) throws IOException {
        var bytes = new ClassPathResource("card-vault/elements/" + name).getContentAsByteArray();
        // frame-ancestors *: any merchant's page may embed the fields (in production, the merchants' own domains).
        return ResponseEntity.ok().contentType(type).header("Content-Security-Policy", "frame-ancestors *").body(bytes);
    }
}
