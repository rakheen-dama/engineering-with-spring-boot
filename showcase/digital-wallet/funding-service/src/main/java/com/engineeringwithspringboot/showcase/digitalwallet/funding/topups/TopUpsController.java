package com.engineeringwithspringboot.showcase.digitalwallet.funding.topups;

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
@RequestMapping("/api/top-ups")
class TopUpsController {

    record NewTopUp(@NotNull @Size(max = 64) String paymentMethodId, @NotNull @Min(100) @Max(1_000_000) Long amount) {
    }

    private final TopUps topups;
    private final Requests requests;
    private final TopUpView.Views views;

    TopUpsController(TopUps topups, Requests requests, TopUpView.Views views) {
        this.topups = topups;
        this.requests = requests;
        this.views = views;
    }

    @Operation(summary = "The caller's top-ups, newest first")
    @GetMapping
    Page<TopUpView> all(@Parameter(hidden = true) @RequestHeader(name = Caller.HEADER, required = false) String user,
                     @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
                     @RequestParam(required = false) @Size(max = 200) String cursor) {
        return views.of(requests.page(Kind.TOP_UP, Caller.person(user), cursor, limit));
    }

    @Operation(summary = "One top-up, with its steps")
    @GetMapping("/{id}")
    TopUpView one(@Parameter(hidden = true) @RequestHeader(name = Caller.HEADER, required = false) String user,
               @PathVariable String id) {
        return requests.find(Kind.TOP_UP, Caller.person(user), id).map(found -> views.of(found, List.of()))
                .orElseThrow(() -> new NotFound("you have no such top-up"));
    }

    @Operation(summary = "Put money in from a linked card",
            description = "202: recorded, and nothing is in the wallet before the network says the charge went through. "
            + "200 for the same request under the same key: the same top-up, as it is now")
    @Parameter(name = IdempotencyKey.HEADER, in = ParameterIn.HEADER, required = true,
            schema = @Schema(type = "string", maxLength = 255))
    @PostMapping
    ResponseEntity<TopUpView> start(
            @Parameter(hidden = true) @RequestHeader(name = Caller.HEADER, required = false) String user,
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyKey.HEADER, required = false) String key,
            @Valid @RequestBody NewTopUp body) {
        var started = topups.start(Caller.person(user), IdempotencyKey.of(key), body.paymentMethodId(), body.amount());
        return ResponseEntity.status(started.isNew() ? HttpStatus.ACCEPTED : HttpStatus.OK)
                .body(views.of(started.request(), started.extraFacts()));
    }
}
