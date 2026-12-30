package com.engineeringwithspringboot.uber.city.web;

import com.engineeringwithspringboot.uber.city.Place;
import com.engineeringwithspringboot.uber.city.phone.Offer;
import com.engineeringwithspringboot.uber.city.phone.PushReceiver;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** What the system calls outside itself: the maps API, and the push provider (APNs, FCM). */
@RestController
class WorldController {

    /** Streets are longer than the straight line, and the city drives at 30 km/h. */
    private static final double DETOUR = 1.3;
    private static final double METRES_PER_SECOND = 8.3;

    record Route(int metres, int seconds) {
    }

    private final PushReceiver receiver;

    WorldController(PushReceiver receiver) {
        this.receiver = receiver;
    }

    @GetMapping("/maps/route")
    Route route(@RequestParam double fromLat, @RequestParam double fromLng, @RequestParam double toLat,
                @RequestParam double toLng) {
        double metres = new Place(fromLat, fromLng).metresTo(new Place(toLat, toLng)) * DETOUR;
        return new Route((int) metres, (int) (metres / METRES_PER_SECOND));
    }

    /** Always 202: a push provider doesn't say whether the phone was on. */
    @PostMapping("/push/{driverId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void push(@PathVariable String driverId, @RequestBody Offer offer) {
        receiver.deliver(driverId, offer);
    }
}
