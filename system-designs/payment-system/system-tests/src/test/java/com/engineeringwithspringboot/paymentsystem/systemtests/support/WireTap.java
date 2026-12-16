package com.engineeringwithspringboot.paymentsystem.systemtests.support;

import com.engineeringwithspringboot.paymentsystem.gateway.ExchangeObserver;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Every request body the gateway passed on, as a proxy's log or a TLS-terminating load balancer would see it. */
public final class WireTap implements ExchangeObserver {

    private final List<String> bodies = new CopyOnWriteArrayList<>();

    @Override
    public void request(String method, String path, byte[] body) {
        bodies.add(method + " " + path + " " + new String(body, StandardCharsets.UTF_8));
    }

    public List<String> seen() {
        return List.copyOf(bodies);
    }
}
