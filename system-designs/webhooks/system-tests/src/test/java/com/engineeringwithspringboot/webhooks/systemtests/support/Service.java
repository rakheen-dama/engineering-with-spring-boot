package com.engineeringwithspringboot.webhooks.systemtests.support;

import com.engineeringwithspringboot.webhooks.delivery.DeliveryApplication;
import com.engineeringwithspringboot.webhooks.gateway.GatewayApplication;
import com.engineeringwithspringboot.webhooks.orders.OrdersApplication;
import com.engineeringwithspringboot.webhooks.receiver.ReceiverApplication;
import com.engineeringwithspringboot.webhooks.subscriptions.SubscriptionsApplication;

/** The design's services, in the order they start: each one's dependencies come before it. */
public enum Service {

    RECEIVER(ReceiverApplication.class, ReceiverApplication.CONFIG_NAME, "receiver"),
    ORDERS(OrdersApplication.class, OrdersApplication.CONFIG_NAME, "orders"),
    SUBSCRIPTIONS(SubscriptionsApplication.class, SubscriptionsApplication.CONFIG_NAME, "subscriptions"),
    DELIVERY(DeliveryApplication.class, DeliveryApplication.CONFIG_NAME, "delivery"),
    GATEWAY(GatewayApplication.class, GatewayApplication.CONFIG_NAME, null);

    final Class<?> main;
    final String configName;
    /** Its database and user (postgres/init.sql), or null. */
    final String database;

    Service(Class<?> main, String configName, String database) {
        this.main = main;
        this.configName = configName;
        this.database = database;
    }
}
