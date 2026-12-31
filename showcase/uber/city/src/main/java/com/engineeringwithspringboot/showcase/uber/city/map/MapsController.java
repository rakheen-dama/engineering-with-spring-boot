package com.engineeringwithspringboot.showcase.uber.city.map;

import com.engineeringwithspringboot.showcase.uber.city.support.InvalidInput;
import com.engineeringwithspringboot.showcase.uber.city.support.Partners;
import com.engineeringwithspringboot.showcase.uber.city.support.Refused;
import com.engineeringwithspringboot.showcase.uber.city.support.Refused.Code;
import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The maps provider, as ride-service knows it (contracts/openapi/internal-api.yaml). */
@Hidden
@RestController
class MapsController {

    /** Streets are longer than the straight line, and the city drives at 30 km/h. */
    private static final double DETOUR = 1.3;
    private static final double METRES_PER_SECOND = 8.3;

    record Route(int metres, int seconds) {
    }

    private final Partners partners;

    MapsController(Partners partners) {
        this.partners = partners;
    }

    @GetMapping("/maps/route")
    Route route(@RequestParam double fromLat, @RequestParam double fromLng, @RequestParam double toLat, @RequestParam double toLng) {
        if (!partners.mapsAnswer()) {
            throw new Refused(Code.MAPS_REFUSED);
        }
        var from = new Place(within(90, "fromLat", fromLat), within(180, "fromLng", fromLng));
        var to = new Place(within(90, "toLat", toLat), within(180, "toLng", toLng));
        double metres = from.metresTo(to) * DETOUR;
        return new Route((int) metres, (int) (metres / METRES_PER_SECOND));
    }

    /** Also refuses NaN, which every comparison with it does. */
    private static double within(int most, String field, double degrees) {
        if (!(Math.abs(degrees) <= most)) {
            throw new InvalidInput(field, "must be between -" + most + " and " + most);
        }
        return degrees;
    }
}
