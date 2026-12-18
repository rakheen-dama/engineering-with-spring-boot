package com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth;

/**
 * Who a request is from, once a login has said so. A signed request (or a publishable key) has a merchant and no
 * username; a session has a username, and a merchant unless it is an operator's.
 */
public record Caller(String username, String merchantId) {

    static Caller merchant(String merchantId) {
        return new Caller(null, merchantId);
    }
}
