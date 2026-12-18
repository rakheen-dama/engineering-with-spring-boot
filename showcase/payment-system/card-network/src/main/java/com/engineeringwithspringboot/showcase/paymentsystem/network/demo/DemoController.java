package com.engineeringwithspringboot.showcase.paymentsystem.network.demo;

import com.engineeringwithspringboot.showcase.paymentsystem.network.demo.Faults.Fault;
import com.engineeringwithspringboot.showcase.paymentsystem.network.demo.Faults.Kind;
import com.engineeringwithspringboot.showcase.paymentsystem.network.demo.Records.NetworkRecord;
import com.engineeringwithspringboot.showcase.paymentsystem.network.demo.Records.Settlement;
import com.engineeringwithspringboot.showcase.paymentsystem.network.support.InvalidInput;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Duration;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The stand-in's controls (contracts/openapi/demo-api.yaml): what it recorded, and what goes wrong next. */
@RestController
@RequestMapping("/demo")
class DemoController {

    record NewFault(@NotNull @Pattern(regexp = "lose_answer|lose_request|slow_answer",
                            message = "must be lose_answer, lose_request or slow_answer") String kind,
                    @Min(1) @Max(20) Integer count, @Min(1) @Max(7000) Integer delayMs) {
    }

    record WaitingFault(String kind, Long delayMs) {
    }

    /** @param holding answers being held now */
    record FaultList(List<WaitingFault> waiting, int holding) {
    }

    record NewSettlement(@NotNull Boolean included,
                         @JsonProperty(required = true) @Min(1) @Max(99_999_999) Long amount) {
    }

    private final Records records;
    private final Faults faults;

    DemoController(Records records, Faults faults) {
        this.records = records;
        this.faults = faults;
    }

    @GetMapping("/authorizations")
    Records.Page authorizations(@RequestParam(required = false) String order) {
        return order == null ? records.latest() : records.ofOrder(order);
    }

    @PutMapping("/authorizations/{reference}/settlement")
    NetworkRecord settleAs(@PathVariable String reference, @Valid @RequestBody NewSettlement settlement) {
        return records.settleAs(reference, new Settlement(settlement.included(), settlement.amount()));
    }

    @GetMapping("/faults")
    FaultList faults() {
        return new FaultList(faults.waiting().stream().map(f -> new WaitingFault(f.kind().name().toLowerCase(),
                f.delay() == null ? null : f.delay().toMillis())).toList(), faults.holding());
    }

    @PostMapping("/faults")
    FaultList add(@Valid @RequestBody NewFault request) {
        var kind = Kind.valueOf(request.kind().toUpperCase());
        if ((kind == Kind.SLOW_ANSWER) != (request.delayMs() != null)) {
            throw new InvalidInput("delayMs", "is needed for slow_answer, and for nothing else");
        }
        var delay = request.delayMs() == null ? null : Duration.ofMillis(request.delayMs());
        faults.add(new Fault(kind, delay), request.count() == null ? 1 : request.count());
        return faults();
    }

    @DeleteMapping("/faults")
    FaultList clear() {
        faults.clear();
        return faults();
    }
}
