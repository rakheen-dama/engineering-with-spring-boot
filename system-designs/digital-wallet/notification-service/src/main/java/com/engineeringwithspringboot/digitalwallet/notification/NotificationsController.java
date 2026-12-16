package com.engineeringwithspringboot.digitalwallet.notification;

import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class NotificationsController {

    private final Notifications notifications;

    NotificationsController(Notifications notifications) {
        this.notifications = notifications;
    }

    @GetMapping("/notifications")
    List<Notifications.Notification> forAccount(@RequestParam String accountId) {
        return notifications.forAccount(accountId);
    }

    /** Internal: episode 6's inline option, called by wallet-service inside a transfer's transaction. */
    @PostMapping("/internal/notifications")
    ResponseEntity<Void> notify(@RequestBody Notifications.Notice notice) {
        notifications.store(notice);
        return ResponseEntity.accepted().build();
    }
}
