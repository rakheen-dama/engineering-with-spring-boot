package com.engineeringwithspringboot.showcase.uber.location.drivers;

import com.engineeringwithspringboot.showcase.uber.location.regions.Place;
import com.engineeringwithspringboot.showcase.uber.location.regions.Regions;
import com.engineeringwithspringboot.showcase.uber.location.support.Refused.Code;
import com.engineeringwithspringboot.showcase.uber.location.web.Latitude;
import com.engineeringwithspringboot.showcase.uber.location.web.Longitude;
import com.engineeringwithspringboot.showcase.uber.location.web.MayAnswer;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The dispatcher's map. The gateway lets nobody else through. */
@RestController
class DispatchController {

    private static final int AT_MOST = 1_000;

    record FreeDrivers(List<Free> drivers, List<Region> regions, Instant serverTime, List<Fact> facts) {
    }

    record Free(String driverId, Position position) {
    }

    record Region(String region, int shard, List<Place> border) {
    }

    private final Drivers drivers;
    private final Regions regions;
    private final InstantSource clock;

    DispatchController(Drivers drivers, Regions regions, InstantSource clock) {
        this.drivers = drivers;
        this.regions = regions;
        this.clock = clock;
    }

    @Operation(operationId = "freeDrivers", summary = "Free drivers around a place, and the regions they were looked for in")
    @GetMapping("/api/dispatch/drivers")
    @MayAnswer(Code.POSITIONS_UNAVAILABLE)
    FreeDrivers freeDrivers(@RequestParam @Latitude double lat, @RequestParam @Longitude double lng,
            @RequestParam(defaultValue = "10000") @Min(value = 1, message = "must be 1 or more")
            @Max(value = 50_000, message = "must be 50000 or less") int radiusMetres) {
        var search = drivers.search(new Place(lat, lng), radiusMetres, AT_MOST);
        return new FreeDrivers(
                search.drivers().stream().map(d -> new Free(d.driverId(), new Position(d.lat(), d.lng(), Instant.ofEpochMilli(d.at())))).toList(),
                search.asked().stream().map(asked -> new Region(asked.region(), asked.shard(), regions.border(asked.region()))).toList(),
                clock.instant().truncatedTo(ChronoUnit.MILLIS), List.of(Fact.regionsAsked(search, drivers.shards())));
    }
}
