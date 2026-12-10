package com.engineeringwithspringboot.apigateway.backend;

import java.net.URI;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * The microservices behind the gateway, each a {@link Backend} on its own port. Started with the app
 * unless {@code ewsb.backends.start=false} (a second gateway instance in front of the same services).
 */
@Component
public class Backends implements DisposableBean {

    /** Every stand-in, by name. {@code inventory-1..3} are three instances of one service (episode 7). */
    static final List<String> NAMES = List.of("orders", "orders-v2", "billing", "users", "admin", "payments",
            "catalog", "cart", "inventory-1", "inventory-2", "inventory-3");

    private final Map<String, Backend> started = new LinkedHashMap<>();
    private final BackendProperties properties;
    private final Payments payments = new Payments();
    private final Carts carts = new Carts();
    private final Catalog catalog = new Catalog();

    public Backends(BackendProperties properties) {
        this.properties = properties;
        if (!properties.start()) return;
        for (var name : NAMES) {
            var backend = new Backend(name, properties.port(name), behaviour(name));
            backend.start();
            started.put(name, backend);
        }
    }

    private Function<Received, Reply> behaviour(String name) {
        return switch (name) {
            case "payments" -> payments;
            case "catalog" -> catalog;
            case "cart" -> carts;
            default -> new Echo(name);
        };
    }

    public URI uri(String name) {
        var backend = started.get(name);
        if (backend != null) return backend.uri();
        var uri = properties.uris().get(name);
        if (uri == null) throw new IllegalArgumentException("no backend called " + name);
        return uri;
    }

    /** Only in the app that started the stand-ins. */
    public Backend get(String name) {
        var backend = started.get(name);
        if (backend == null) throw new IllegalArgumentException("backend " + name + " does not run in this app");
        return backend;
    }

    public Collection<Backend> all() {
        return started.values();
    }

    public List<String> names() {
        return NAMES;
    }

    public Payments payments() {
        return payments;
    }

    public Catalog catalog() {
        return catalog;
    }

    public void resetAll() {
        started.values().forEach(Backend::reset);
        payments.resetFaults();
        carts.clear();
        catalog.reset();
    }

    @Override
    public void destroy() {
        payments.releaseStalled();
        catalog.releaseReads();
        started.values().forEach(Backend::stop);
    }
}
