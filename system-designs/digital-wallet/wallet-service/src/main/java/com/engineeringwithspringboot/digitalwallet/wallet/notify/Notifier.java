package com.engineeringwithspringboot.digitalwallet.wallet.notify;

import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 6: how notification-service hears of a completed transaction. Called inside its database transaction. */
public interface Notifier {

    void completed(JdbcClient db, Notice notice);
}
