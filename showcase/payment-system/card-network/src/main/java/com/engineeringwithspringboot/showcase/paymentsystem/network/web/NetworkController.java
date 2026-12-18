package com.engineeringwithspringboot.showcase.paymentsystem.network.web;

import com.engineeringwithspringboot.showcase.paymentsystem.network.authorizations.Authorization;
import com.engineeringwithspringboot.showcase.paymentsystem.network.authorizations.Network;
import com.engineeringwithspringboot.showcase.paymentsystem.network.authorizations.Network.SettlementFile;
import com.engineeringwithspringboot.showcase.paymentsystem.network.demo.Faults;
import com.engineeringwithspringboot.showcase.paymentsystem.network.demo.Faults.Kind;
import com.engineeringwithspringboot.showcase.paymentsystem.network.support.NotFound;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.time.LocalDate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The network as an acquirer sees it (contracts/openapi/internal-api.yaml), in JSON where a real one speaks ISO 8583. */
@RestController
class NetworkController {

    record NewAuthorization(@NotBlank String reference, @NotBlank String order, @NotBlank String merchant,
                            @NotNull @Pattern(regexp = "[0-9]{12,19}", message = "must be 12 to 19 digits") String pan,
                            @NotNull @Min(1) @Max(12) Integer expMonth, @NotNull Integer expYear,
                            @NotNull @Positive Long amount, @NotBlank String currency) {

        @Override
        public String toString() {
            return "NewAuthorization[" + reference + "]";
        }
    }

    record NewReversal(@NotBlank String reference) {
    }

    private final Network network;
    private final Faults faults;

    NetworkController(Network network, Faults faults) {
        this.network = network;
        this.faults = faults;
    }

    @PostMapping("/authorizations")
    ResponseEntity<Authorization> authorize(@Valid @RequestBody NewAuthorization request) throws InterruptedException {
        var fault = faults.next();
        if (fault != null && fault.kind() == Kind.LOSE_REQUEST) {
            faults.hold(fault);                                   // it never arrived, as far as the network knows
            return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT).build();
        }
        var authorization = network.authorize(new Network.Request(request.reference(), request.order(),
                request.merchant(), request.pan(), request.amount(), request.currency()));
        if (fault != null) {
            faults.hold(fault);                                   // decided and committed; only the answer is late
        }
        return ResponseEntity.ok(authorization);
    }

    @GetMapping("/inquiries/{reference}")
    Authorization inquire(@PathVariable String reference) {
        return network.find(reference).orElseThrow(() -> new NotFound("the network never received this reference"));
    }

    @PostMapping("/reversals")
    Authorization reverse(@Valid @RequestBody NewReversal reversal) {
        return network.reverse(reversal.reference())
                .orElseThrow(() -> new NotFound("the network never received this reference; it will be refused if it comes"));
    }

    @GetMapping("/settlement-files/{date}")
    SettlementFile settlementFile(@PathVariable LocalDate date) {
        return network.settlementFile(date);
    }
}
