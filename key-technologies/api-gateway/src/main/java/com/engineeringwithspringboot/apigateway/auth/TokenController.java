package com.engineeringwithspringboot.apigateway.auth;

import java.time.Duration;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The identity provider's token endpoint, for curl and k6. A real one would check a password first. */
@RestController
class TokenController {

    private final IdentityProvider idp;

    TokenController(IdentityProvider idp) {
        this.idp = idp;
    }

    @PostMapping(value = "/idp/token", produces = "text/plain")
    String token(@RequestParam String user) {
        return idp.issue(user, Duration.ofMinutes(15));
    }
}
