package com.engineeringwithspringboot.showcase.digitalwallet.outside.demo;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.events.Events;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.events.Sender;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.faults.Faults;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.network.Kind;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.network.Payment;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.network.Payments;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.NotFound;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The payment network's faults, and what it recorded (contracts/openapi/demo-api.yaml). */
@RestController
@RequestMapping("/api/demo/network")
class DemoController {

    record Sent(int sent) {
    }

    record Records(List<Payment> charges, List<Payment> payouts, List<Events.Recorded> events) {
    }

    private final Faults faults;
    private final Payments payments;
    private final Events events;
    private final Sender sender;

    DemoController(Faults faults, Payments payments, Events events, Sender sender) {
        this.faults = faults;
        this.payments = payments;
        this.events = events;
        this.sender = sender;
    }

    @Operation(summary = "What is switched on")
    @GetMapping("/faults")
    Faults.State faults() {
        return faults.now();
    }

    @Operation(summary = "Switch faults on or off; only the fields sent change")
    @PutMapping("/faults")
    Faults.State setFaults(@RequestBody Faults.Change change) {
        return faults.set(change);
    }

    @Operation(summary = "Send lost events now")
    @PostMapping("/lost-events/send")
    Sent sendLost() {
        return new Sent(sender.sendLost());
    }

    @Operation(summary = "Send a paid payout back")
    @PostMapping("/payouts/{id}/send-back")
    Payment sendBack(@PathVariable String id) {
        if (!id.matches("po_[0-9A-Za-z]{24}")) {
            throw new NotFound("no such payout");
        }
        return payments.sendBack(id);
    }

    @Operation(summary = "What the network recorded, newest first, at most 50 of each; with reference, all for that one")
    @GetMapping("/records")
    Records records(@RequestParam(required = false)
                    @Pattern(regexp = "[\\x20-\\x7e]{0,64}", message = "must be at most 64 plain characters") String reference) {
        return new Records(payments.latest(Kind.CHARGE, reference), payments.latest(Kind.PAYOUT, reference),
                events.latest(reference));
    }
}
