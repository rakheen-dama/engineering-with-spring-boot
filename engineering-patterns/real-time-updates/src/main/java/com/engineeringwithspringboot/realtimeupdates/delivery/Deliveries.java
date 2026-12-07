package com.engineeringwithspringboot.realtimeupdates.delivery;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Looks a strategy up by its URL key ({@code ?strategy=sse}) and checks it speaks the transport asked for. */
@Component
public class Deliveries {

    private final Map<String, Delivery> byKey;

    Deliveries(Map<String, Delivery> byKey) {
        this.byKey = byKey;
    }

    public Delivery get(String key) {
        var delivery = byKey.get(key);
        if (delivery == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "unknown strategy '%s', try one of %s".formatted(key, byKey.keySet()));
        }
        return delivery;
    }

    public <T extends Delivery> T get(String key, Class<T> transport) {
        if (get(key) instanceof Delivery d && transport.isInstance(d)) return transport.cast(d);
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "strategy '%s' is not a %s".formatted(key, transport.getSimpleName()));
    }
}
