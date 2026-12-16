package com.engineeringwithspringboot.paymentsystem.payments.merchant;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal only (the gateway routes none of it): onboarding, and the credential lookups the gateway makes to
 * authenticate a request.
 */
@RestController
@RequestMapping("/internal")
class MerchantsController {

    private final Merchants merchants;

    MerchantsController(Merchants merchants) {
        this.merchants = merchants;
    }

    record NewMerchant(String name) {
    }

    @PostMapping("/merchants")
    @ResponseStatus(HttpStatus.CREATED)
    Merchant create(@RequestBody NewMerchant request) {
        return merchants.create(request.name());
    }

    record Credential(String merchantId, String secretKey) {
    }

    /** API-key authentication: who owns the secret key with this hash. The key itself is not returned. */
    @GetMapping("/api-keys/{sha256}")
    ResponseEntity<Credential> apiKey(@PathVariable String sha256) {
        return ResponseEntity.of(merchants.bySecretKeyHash(sha256).map(m -> new Credential(m.id(), null)));
    }

    /** Request signing and publishable-key requests: the merchant, and the secret the gateway checks signatures with. */
    @GetMapping("/signing-keys/{publishableKey}")
    ResponseEntity<Credential> signingKey(@PathVariable String publishableKey) {
        return ResponseEntity.of(merchants.byPublishableKey(publishableKey).map(m -> new Credential(m.id(), m.secretKey())));
    }
}
