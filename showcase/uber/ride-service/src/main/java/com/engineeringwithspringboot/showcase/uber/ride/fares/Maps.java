package com.engineeringwithspringboot.showcase.uber.ride.fares;

import com.engineeringwithspringboot.showcase.uber.ride.RideProperties;
import com.engineeringwithspringboot.showcase.uber.ride.support.Http;
import com.engineeringwithspringboot.showcase.uber.ride.support.OutageLog;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused.Code;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Duration;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * The maps provider: metres and seconds by road. Without it there is no price. It is asked again only if it failed quickly: two
 * full tries would take longer than the gateway waits.
 */
@Component
class Maps {

    private static final Duration ANSWER = Duration.ofSeconds(2);
    private static final Duration QUICKLY = Duration.ofSeconds(1);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Route(Integer metres, Integer seconds) {
    }

    private final OutageLog log = new OutageLog(LoggerFactory.getLogger(Maps.class), "The maps API");
    private final RestClient city;

    Maps(RestClient.Builder builder, RideProperties properties) {
        this.city = Http.client(builder, properties.city(), ANSWER);
    }

    Route route(Place from, Place to) {
        long began = System.nanoTime();
        try {
            try {
                return ask(from, to);
            } catch (RestClientException e) {
                if (System.nanoTime() - began > QUICKLY.toNanos()) {
                    throw e;
                }
                return ask(from, to);
            }
        } catch (RestClientException e) {
            log.failed(e);
            throw new Refused(Code.PRICE_UNAVAILABLE);
        }
    }

    private Route ask(Place from, Place to) {
        var route = city.get().uri("/maps/route?fromLat={a}&fromLng={b}&toLat={c}&toLng={d}", from.lat(), from.lng(), to.lat(), to.lng())
                .retrieve().body(Route.class);
        if (route == null || route.metres() == null || route.seconds() == null || route.metres() < 0 || route.seconds() < 0) {
            throw new RestClientException("an answer without a route");
        }
        log.answered();
        return route;
    }
}
