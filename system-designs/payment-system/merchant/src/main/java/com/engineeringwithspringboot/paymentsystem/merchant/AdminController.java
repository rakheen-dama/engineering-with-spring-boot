package com.engineeringwithspringboot.paymentsystem.merchant;

import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What the shop received, for the contracts and the demo; and the switch that takes its webhook endpoint down. */
@RestController
@RequestMapping("/admin")
class AdminController {

    private final Recorder recorder;
    private final WebhookReceiver webhooks;

    AdminController(Recorder recorder, WebhookReceiver webhooks) {
        this.recorder = recorder;
        this.webhooks = webhooks;
    }

    @GetMapping("/received")
    List<Recorder.Received> received() {
        return recorder.received();
    }

    @GetMapping("/webhooks")
    List<Recorder.Webhook> webhooks() {
        return recorder.webhooks();
    }

    @GetMapping("/webhooks/registered")
    Map<String, Boolean> registered() {
        return Map.of("registered", webhooks.registered());
    }

    @PostMapping("/webhooks/down")
    Map<String, Boolean> down(@RequestParam boolean down) {
        webhooks.down.set(down);
        return Map.of("down", down);
    }
}
