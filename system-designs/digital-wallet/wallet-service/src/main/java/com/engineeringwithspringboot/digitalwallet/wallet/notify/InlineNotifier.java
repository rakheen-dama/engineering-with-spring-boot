package com.engineeringwithspringboot.digitalwallet.wallet.notify;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

/**
 * Episode 6's ❌ option: call notification-service before committing, so a transfer is never completed without its
 * notification. The call happens while the transfer holds its account rows locked: a slow notification-service makes
 * every other transfer on those accounts wait, and one that is down fails the transfer (the money stays put, the
 * user gets a 503 for a notification).
 */
public class InlineNotifier implements Notifier {

    private final RestClient notifications;

    public InlineNotifier(RestClient notifications) {
        this.notifications = notifications;
    }

    @Override
    public void completed(JdbcClient db, Notice notice) {
        notifications.post().uri("/internal/notifications").body(notice).retrieve().toBodilessEntity();
    }
}
