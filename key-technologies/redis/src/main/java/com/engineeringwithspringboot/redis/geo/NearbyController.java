package com.engineeringwithspringboot.redis.geo;

import java.util.Set;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/places")
class NearbyController {

    private final NearbyPlaces places;

    NearbyController(NearbyPlaces places) {
        this.places = places;
    }

    @PutMapping("/{name}")
    void add(@PathVariable String name, @RequestParam double lon, @RequestParam double lat) {
        places.add(name, lon, lat);
    }

    @GetMapping
    Set<String> within(@RequestParam double lon, @RequestParam double lat, @RequestParam(defaultValue = "5") double km) {
        return places.within(lon, lat, km);
    }
}
