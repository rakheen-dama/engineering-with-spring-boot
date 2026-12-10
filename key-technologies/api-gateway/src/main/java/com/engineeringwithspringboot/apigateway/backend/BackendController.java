package com.engineeringwithspringboot.apigateway.backend;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/**
 * What each stand-in backend received, for curl and k6: the gateway's effect seen from behind it.
 * Not a gateway route: plain Spring MVC on the gateway app's own port.
 */
@RestController
@RequestMapping("/backends")
class BackendController {

    private final Backends backends;

    BackendController(Backends backends) {
        this.backends = backends;
    }

    /** Request count per backend, and whether it is up. */
    @GetMapping
    Map<String, Object> received() {
        var out = new LinkedHashMap<String, Object>();
        for (var b : backends.all()) {
            out.put(b.name(), Map.of("received", b.received().size(), "running", b.running(), "uri", b.uri()));
        }
        return out;
    }

    @DeleteMapping
    void reset() {
        backends.resetAll();
    }

    /** Episode 7: take one instance down, or bring it back. */
    @PostMapping("/{name}/{action:stop|start}")
    void stopOrStart(@PathVariable String name, @PathVariable String action) {
        var backend = backends.get(name);
        if (action.equals("stop")) backend.stop();
        else backend.start();
    }

    /** Episode 6: the next charge succeeds, then the service answers 503. */
    @PostMapping("/payments/fail-next-charge-after-charging")
    void failNextChargeAfterCharging() {
        backends.payments().failNextChargeAfterCharging();
    }

    /** Episode 6: the next charge succeeds but its reply stalls past the gateway's read timeout. */
    @PostMapping("/payments/stall-next-charge")
    void stallNextCharge() {
        backends.payments().stallNextCharge();
    }

    @PostMapping("/payments/release")
    void release() {
        backends.payments().releaseStalled();
    }
}
