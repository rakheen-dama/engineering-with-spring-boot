package com.engineeringwithspringboot.showcase.digitalwallet.funding.cashouts;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Kind;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Requests;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.NotFound;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Page;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.web.Caller;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.web.IdempotencyKey;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/cash-outs")
class CashOutsController {

    record NewCashOut(@NotNull @Size(max = 64) String paymentMethodId, @NotNull @Min(1) @Max(1_000_000) Long amount) {
    }

    private final CashOuts cashouts;
    private final Requests requests;
    private final CashOutView.Views views;

    CashOutsController(CashOuts cashouts, Requests requests, CashOutView.Views views) {
        this.cashouts = cashouts;
        this.requests = requests;
        this.views = views;
    }

    @Operation(summary = "The caller's cash-outs, newest first")
    @GetMapping
    Page<CashOutView> all(@Parameter(hidden = true) @RequestHeader(name = Caller.HEADER, required = false) String user,
                     @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
                     @RequestParam(required = false) @Size(max = 200) String cursor) {
        return views.of(requests.page(Kind.CASH_OUT, Caller.person(user), cursor, limit));
    }

    @Operation(summary = "One cash-out, with its steps")
    @GetMapping("/{id}")
    CashOutView one(@Parameter(hidden = true) @RequestHeader(name = Caller.HEADER, required = false) String user,
               @PathVariable String id) {
        return requests.find(Kind.CASH_OUT, Caller.person(user), id).map(found -> views.of(found, List.of()))
                .orElseThrow(() -> new NotFound("you have no such cash-out"));
    }

    @Operation(summary = "Send money to a linked bank",
            description = "202 with how far it came; the rest happens by itself, so a new request would be a second "
            + "cash-out. 200 for the same request under the same key: the same cash-out, as it is now")
    @Parameter(name = IdempotencyKey.HEADER, in = ParameterIn.HEADER, required = true,
            schema = @Schema(type = "string", maxLength = 255))
    @PostMapping
    ResponseEntity<CashOutView> start(
            @Parameter(hidden = true) @RequestHeader(name = Caller.HEADER, required = false) String user,
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyKey.HEADER, required = false) String key,
            @Valid @RequestBody NewCashOut body) {
        var started = cashouts.start(Caller.person(user), IdempotencyKey.of(key), body.paymentMethodId(), body.amount());
        return ResponseEntity.status(started.isNew() ? HttpStatus.ACCEPTED : HttpStatus.OK)
                .body(views.of(started.request(), started.extraFacts()));
    }
}
