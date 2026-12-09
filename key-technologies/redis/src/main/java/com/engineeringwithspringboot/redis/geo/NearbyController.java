package com.engineeringwithspringboot.redis.geo;

import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/places")
class NearbyController {

    private final NearbyPlaces places;

    NearbyController(NearbyPlaces places) {
        this.places = places;
    }

    @PutMapping("/{name}")
    void add(@PathVariable String name, @RequestParam double lon, @RequestParam double lat) {
        requireCoordinates(lon, lat);
        places.add(name, lon, lat);
    }

    @GetMapping
    Set<String> within(@RequestParam double lon, @RequestParam double lat, @RequestParam(defaultValue = "5") double km) {
        requireCoordinates(lon, lat);
        if (!Double.isFinite(km) || km < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "km must be a finite number, zero or more");
        return places.within(lon, lat, km);
    }

    /** Redis's geo range: longitude ±180, latitude ±85.05112878 (the poles do not fit a Web Mercator geohash). */
    private static void requireCoordinates(double lon, double lat) {
        if (!(Math.abs(lon) <= 180 && Math.abs(lat) <= 85.05112878)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "lon must be within ±180 and lat within ±85.05112878");
        }
    }
}
