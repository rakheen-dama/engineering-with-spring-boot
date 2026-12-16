package com.engineeringwithspringboot.paymentsystem.gateway;

/**
 * A test seam: sees every request body the gateway passes on, as a proxy's or load balancer's log could. Episode 3's
 * contract looks there for card numbers. The application registers none.
 */
public interface ExchangeObserver {

    void request(String method, String path, byte[] body);
}
