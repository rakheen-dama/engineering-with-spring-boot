package com.engineeringwithspringboot.digitalwallet.notification;

import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Stores a notice once per user account it touched: the payer ({@code OUT}) and the payee ({@code IN}); the wallet's
 * own system accounts are nobody to tell. A second delivery of the same notice adds nothing.
 */
@Component
class Notifications {

    /** A completed wallet transaction (contracts/events/wallet-transaction.schema.json). */
    record Notice(UUID transactionId, String kind, String from, String to, long amount) {
    }

    record Notification(UUID transactionId, String accountId, String kind, String direction, long amount) {
    }

    private final JdbcClient db;
    private final ObjectProvider<NotificationHooks> hooks;

    Notifications(JdbcClient db, ObjectProvider<NotificationHooks> hooks) {
        this.db = db;
        this.hooks = hooks;
    }

    void store(Notice notice) {
        hooks.orderedStream().forEach(h -> h.beforeStore(notice.transactionId()));
        store(notice, notice.from(), "OUT");
        store(notice, notice.to(), "IN");
    }

    List<Notification> forAccount(String accountId) {
        return db.sql("""
                SELECT transaction_id, account_id, kind, direction, amount FROM notifications
                WHERE account_id = :account ORDER BY created_at""").param("account", accountId)
                .query(Notification.class).list();
    }

    private void store(Notice notice, String account, String direction) {
        if (account == null || account.startsWith("sys:")) {
            return;
        }
        db.sql("""
                INSERT INTO notifications (transaction_id, account_id, kind, direction, amount)
                VALUES (:tx, :account, :kind, :direction, :amount) ON CONFLICT DO NOTHING""")
                .param("tx", notice.transactionId()).param("account", account).param("kind", notice.kind())
                .param("direction", direction).param("amount", notice.amount()).update();
    }
}
