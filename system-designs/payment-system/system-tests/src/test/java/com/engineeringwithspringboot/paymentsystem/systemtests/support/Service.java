package com.engineeringwithspringboot.paymentsystem.systemtests.support;

import com.engineeringwithspringboot.paymentsystem.gateway.GatewayApplication;
import com.engineeringwithspringboot.paymentsystem.merchant.MerchantApplication;
import com.engineeringwithspringboot.paymentsystem.network.NetworkApplication;
import com.engineeringwithspringboot.paymentsystem.payments.PaymentsApplication;
import com.engineeringwithspringboot.paymentsystem.reconciliation.ReconciliationApplication;
import com.engineeringwithspringboot.paymentsystem.vault.VaultApplication;
import com.engineeringwithspringboot.paymentsystem.webhooks.WebhooksApplication;

/** The design's services and the two stand-ins, in the order they start (each only calls ones started before it,
 *  except the merchant's webhook endpoint, which webhook-service calls once the merchant has registered it). */
public enum Service {

    NETWORK(NetworkApplication.class, NetworkApplication.CONFIG_NAME, null),
    VAULT(VaultApplication.class, VaultApplication.CONFIG_NAME, "vault"),
    PAYMENTS(PaymentsApplication.class, PaymentsApplication.CONFIG_NAME, "payments"),
    RECONCILIATION(ReconciliationApplication.class, ReconciliationApplication.CONFIG_NAME, "reconciliation"),
    WEBHOOKS(WebhooksApplication.class, WebhooksApplication.CONFIG_NAME, "webhooks"),
    GATEWAY(GatewayApplication.class, GatewayApplication.CONFIG_NAME, null),
    MERCHANT(MerchantApplication.class, MerchantApplication.CONFIG_NAME, null);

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
