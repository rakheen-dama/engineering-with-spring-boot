package com.engineeringwithspringboot.showcase.paymentsystem.vault.web;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.network.Authorizations;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.network.Authorizations.Charge;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.network.Authorizations.Outcome;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** payment-service's way to the card network. It sends a token and gets an outcome; the number stays here. */
@RestController
class AuthorizationsController {

    record NewAuthorization(@NotBlank String reference, @NotBlank String order, @NotBlank String merchantId,
                            @NotNull @Positive Long amount, @NotBlank String currency, @NotBlank String token) {
    }

    private final Authorizations authorizations;

    AuthorizationsController(Authorizations authorizations) {
        this.authorizations = authorizations;
    }

    @PostMapping("/internal/authorizations")
    Outcome authorize(@Valid @RequestBody NewAuthorization request) {
        return authorizations.authorize(new Charge(request.reference(), request.order(), request.merchantId(),
                request.amount(), request.currency(), request.token()));
    }
}
