package com.engineeringwithspringboot.digitalwallet.network;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Switches faults on (each value: how many of the next charges, payouts or events it applies to) and reports what the
 * outside world saw. {@code curl -X POST localhost:8704/admin/faults -H 'Content-Type: application/json' -d
 * '{"lostReplies": 1}'}
 */
@RestController
class AdminController {

    private final Network network;
    private final Webhooks webhooks;

    AdminController(Network network, Webhooks webhooks) {
        this.network = network;
        this.webhooks = webhooks;
    }

    @PostMapping("/admin/faults")
    Map<String, Integer> faults(@RequestBody Map<String, Integer> faults) {
        var f = network.faults;
        faults.forEach((name, count) -> {
            switch (name) {
                case "declineAfterAccept" -> f.declineAfterAccept.set(count);
                case "lostReplies" -> f.lostReplies.set(count);
                case "failPayouts" -> f.failPayouts.set(count);
                case "duplicateEvents" -> f.duplicateEvents.set(count);
                case "duplicateAsNewEvent" -> f.duplicateAsNewEvent.set(count);
                case "dropEvents" -> f.dropEvents.set(count);
                case "holdEvents" -> f.holdEvents.set(count);
                default -> throw new IllegalArgumentException("no fault " + name);
            }
        });
        return current();
    }

    @GetMapping("/admin/faults")
    Map<String, Integer> current() {
        var f = network.faults;
        var current = new LinkedHashMap<String, Integer>();
        current.put("declineAfterAccept", f.declineAfterAccept.get());
        current.put("lostReplies", f.lostReplies.get());
        current.put("failPayouts", f.failPayouts.get());
        current.put("duplicateEvents", f.duplicateEvents.get());
        current.put("duplicateAsNewEvent", f.duplicateAsNewEvent.get());
        current.put("dropEvents", f.dropEvents.get());
        current.put("holdEvents", f.holdEvents.get());
        return current;
    }

    @PostMapping("/admin/webhooks/release")
    Map<String, Integer> release() {
        return Map.of("released", webhooks.release());
    }

    /** Money charged (settled) and paid out, and how many charges and payouts are still processing. */
    @GetMapping("/admin/totals")
    Map<String, Long> totals() {
        return network.totals();
    }

    @GetMapping("/admin/events")
    List<Webhooks.Event> events() {
        return webhooks.sent();
    }
}
