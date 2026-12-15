package com.engineeringwithspringboot.webhooks.orders;

import com.engineeringwithspringboot.webhooks.orders.publish.CommitHook;
import com.engineeringwithspringboot.webhooks.orders.publish.EventPublisher;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** Creates, pays and ships orders; every change emits one event through the configured {@link EventPublisher}. */
@Service
public class Orders {

    private final JdbcClient jdbc;
    private final EventPublisher publisher;
    private final CommitHook hook;
    private final JsonMapper json;
    private final Clock clock = Clock.systemUTC();

    Orders(JdbcClient jdbc, EventPublisher publisher, ObjectProvider<CommitHook> hook, JsonMapper json) {
        this.jdbc = jdbc;
        this.publisher = publisher;
        this.hook = hook.getIfAvailable(() -> CommitHook.NONE);
        this.json = json;
    }

    @Transactional
    public Order create(String accountId, long amountCents) {
        var order = jdbc.sql("""
                INSERT INTO orders (id, account_id, amount_cents, status, version)
                VALUES (:id, :account, :amount, 'CREATED', 1)
                RETURNING id, account_id, amount_cents, status, version, created_at""")
                .param("id", UUID.randomUUID()).param("account", accountId).param("amount", amountCents)
                .query(Order.class).single();
        emit("order.created", order);
        return order;
    }

    @Transactional
    public Order pay(String accountId, UUID id) {
        return transition(accountId, id, "CREATED", "PAID", "order.paid");
    }

    @Transactional
    public Order ship(String accountId, UUID id) {
        return transition(accountId, id, "PAID", "SHIPPED", "order.shipped");
    }

    public Optional<Order> find(String accountId, UUID id) {
        return jdbc.sql("SELECT * FROM orders WHERE account_id = :account AND id = :id")
                .param("account", accountId).param("id", id).query(Order.class).optional();
    }

    public List<Order> list(String accountId) {
        return jdbc.sql("SELECT * FROM orders WHERE account_id = :account ORDER BY created_at, id")
                .param("account", accountId).query(Order.class).list();
    }

    private Order transition(String accountId, UUID id, String from, String to, String eventType) {
        var order = jdbc.sql("""
                UPDATE orders SET status = :to, version = version + 1
                WHERE account_id = :account AND id = :id AND status = :from
                RETURNING id, account_id, amount_cents, status, version, created_at""")
                .param("to", to).param("account", accountId).param("id", id).param("from", from)
                .query(Order.class).optional()
                .orElseThrow(() -> find(accountId, id).isPresent()
                        ? new ResponseStatusException(HttpStatus.CONFLICT, "order is not " + from)
                        : new ResponseStatusException(HttpStatus.NOT_FOUND));
        emit(eventType, order);
        return order;
    }

    /** Hands the event to the publisher inside the transaction, and again once it has committed. */
    private void emit(String type, Order order) {
        var event = OrderEvent.of(type, order, clock.instant());
        var payload = json.writeValueAsString(event);
        publisher.inTransaction(event, payload);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                hook.afterCommit(event);
                publisher.afterCommit(event, payload);
            }
        });
    }
}
