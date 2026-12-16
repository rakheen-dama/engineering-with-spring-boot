package com.engineeringwithspringboot.digitalwallet.systemtests.support;

import com.engineeringwithspringboot.digitalwallet.funding.FundingApplication;
import com.engineeringwithspringboot.digitalwallet.gateway.GatewayApplication;
import com.engineeringwithspringboot.digitalwallet.network.NetworkApplication;
import com.engineeringwithspringboot.digitalwallet.notification.NotificationApplication;
import com.engineeringwithspringboot.digitalwallet.wallet.WalletApplication;

/**
 * The design's services and the payment-network stand-in, in the order they start (each only calls ones started
 * before it, except the network's webhooks, which go through the gateway once it is up; they are retried).
 */
public enum Service {

    NETWORK(NetworkApplication.class, NetworkApplication.CONFIG_NAME, null),
    NOTIFICATION(NotificationApplication.class, NotificationApplication.CONFIG_NAME, "notification"),
    WALLET(WalletApplication.class, WalletApplication.CONFIG_NAME, "wallet"),
    FUNDING(FundingApplication.class, FundingApplication.CONFIG_NAME, "funding"),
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
