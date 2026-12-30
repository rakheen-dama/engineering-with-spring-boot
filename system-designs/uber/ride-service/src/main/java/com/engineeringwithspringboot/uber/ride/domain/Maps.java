package com.engineeringwithspringboot.uber.ride.domain;

import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/** The maps provider: distance and duration by road. Asked twice at most; without it there is no price (503). */
public class Maps {

    public record Route(int metres, int seconds) {
    }

    private final RestClient http;

    public Maps(RestClient http) {
        this.http = http;
    }

    Route route(Place from, Place to) {
        try {
            return ask(from, to);
        } catch (ResourceAccessException e) {
            return ask(from, to);
        }
    }

    private Route ask(Place from, Place to) {
        return http.get().uri("/maps/route?fromLat={a}&fromLng={b}&toLat={c}&toLng={d}",
                from.lat(), from.lng(), to.lat(), to.lng()).retrieve().body(Route.class);
    }
}
