package com.engineeringwithspringboot.showcase.paymentsystem.payments.web;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.merchants.Merchants;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OperatorController {

    record NewMerchant(@NotBlank @Size(max = 100) String name) {
    }

    private final Merchants merchants;

    OperatorController(Merchants merchants) {
        this.merchants = merchants;
    }

    @Operation(summary = "Onboard a merchant; the only time its secret key is shown")
    @PostMapping("/operator/merchants")
    ResponseEntity<Merchants.Onboarded> onboard(@Valid @RequestBody NewMerchant body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(merchants.onboard(body.name()));
    }
}
