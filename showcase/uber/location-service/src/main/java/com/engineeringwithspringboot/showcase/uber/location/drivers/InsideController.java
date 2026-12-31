package com.engineeringwithspringboot.showcase.uber.location.drivers;

import com.engineeringwithspringboot.showcase.uber.location.regions.Place;
import com.engineeringwithspringboot.showcase.uber.location.web.Latitude;
import com.engineeringwithspringboot.showcase.uber.location.web.Longitude;
import com.engineeringwithspringboot.showcase.uber.location.web.UserId;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What matching-service and ride-service ask (contracts/openapi/internal-api.yaml). */
@Hidden
@RestController
class InsideController {

    /** @param region where the place is: matching-service groups riders by it */
    record Nearby(String region, int shard, int regionsAsked, List<Candidate> drivers) {
    }

    record Candidate(String driverId, double metres) {
    }

    /** @param position null if nothing is known */
    record DriverPosition(Position position) {
    }

    private final Drivers drivers;

    InsideController(Drivers drivers) {
        this.drivers = drivers;
    }

    @GetMapping("/internal/drivers/nearby")
    Nearby nearby(@RequestParam @Latitude double lat, @RequestParam @Longitude double lng,
            @RequestParam @Min(value = 1, message = "must be 1 or more") @Max(value = 50_000, message = "must be 50000 or less") int radiusMetres,
            @RequestParam @Min(value = 1, message = "must be 1 or more") @Max(value = 1_000, message = "must be 1000 or less") int limit) {
        var search = drivers.search(new Place(lat, lng), radiusMetres, limit);
        var home = search.asked().getFirst();
        return new Nearby(home.region(), home.shard(), search.asked().size(),
                search.drivers().stream().map(d -> new Candidate(d.driverId(), d.metres())).toList());
    }

    @GetMapping("/internal/drivers/{driverId}/position")
    DriverPosition position(@PathVariable @UserId String driverId) {
        return new DriverPosition(drivers.position(driverId).orElse(null));
    }
}
