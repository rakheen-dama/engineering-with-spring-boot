package com.engineeringwithspringboot.paymentsystem.network;

import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Test and demo controls: faults, and what the network did for one order (the contracts' ground truth). */
@RestController
@RequestMapping("/admin")
class AdminController {

    private final Network network;
    private final Faults faults;

    AdminController(Network network, Faults faults) {
        this.network = network;
        this.faults = faults;
    }

    record FaultRequest(Faults.Mode mode, int count) {
    }

    @PostMapping("/faults")
    void faults(@RequestBody FaultRequest request) {
        faults.add(request.mode(), Math.max(request.count(), 1));
    }

    /** Standing conditions for every authorization (the measurements): {"latencyMillis": 250, "lostResponseRate": 0.01}. */
    @PostMapping("/conditions")
    Faults.Conditions conditions(@RequestBody Faults.Conditions conditions) {
        faults.conditions(conditions);
        return conditions;
    }

    record Omission(String reference) {
    }

    /** Leaves an approval out of the settlement file: it was approved, and is never paid (episode 10). */
    @PostMapping("/settlement/omit")
    void omit(@RequestBody Omission omission) {
        network.omitFromSettlement(omission.reference());
    }

    @PostMapping("/release")
    void release() {
        faults.release();
    }

    @GetMapping("/held")
    Map<String, Integer> held() {
        return Map.of("held", faults.held());
    }

    /** Every authorization for an order, oldest first. Approved and not reversed is money the customer paid. */
    @GetMapping("/authorizations")
    List<Authorization> authorizations(@RequestParam String order) {
        return network.forOrder(order);
    }
}
