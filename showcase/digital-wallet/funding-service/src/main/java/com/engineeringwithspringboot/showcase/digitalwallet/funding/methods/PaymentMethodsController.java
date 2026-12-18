package com.engineeringwithspringboot.showcase.digitalwallet.funding.methods;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.web.Caller;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/payment-methods")
class PaymentMethodsController {

    record NewLink(@NotNull @Pattern(regexp = "test-card|test-card-declined|test-bank",
            message = "must be test-card, test-card-declined or test-bank") String testToken) {
    }

    record Links(List<PaymentMethod.View> items) {
    }

    private final PaymentMethods methods;

    PaymentMethodsController(PaymentMethods methods) {
        this.methods = methods;
    }

    @Operation(summary = "The caller's linked cards and banks, oldest first")
    @GetMapping
    Links all(@Parameter(hidden = true) @RequestHeader(name = Caller.HEADER, required = false) String user) {
        return new Links(methods.of(Caller.person(user)).stream().map(PaymentMethod::view).toList());
    }

    @Operation(summary = "Link a card or bank", description = "200 with the one they have when it was linked before")
    @PostMapping
    ResponseEntity<PaymentMethod.View> link(
            @Parameter(hidden = true) @RequestHeader(name = Caller.HEADER, required = false) String user,
            @Valid @RequestBody NewLink body) {
        var linking = methods.link(Caller.person(user), body.testToken());
        return ResponseEntity.status(linking.isNew() ? HttpStatus.CREATED : HttpStatus.OK).body(linking.method().view());
    }
}
