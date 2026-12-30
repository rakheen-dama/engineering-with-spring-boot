package com.engineeringwithspringboot.showcase.uber.location.drivers;

import com.engineeringwithspringboot.showcase.uber.location.regions.Place;
import com.engineeringwithspringboot.showcase.uber.location.web.Latitude;
import com.engineeringwithspringboot.showcase.uber.location.web.Longitude;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** Where a phone says it is. {@code seq} counts the pings of a session: a late one is told from a new one. */
record Ping(
        @NotNull(message = "is required") UUID session,
        @NotNull(message = "is required") @Min(value = 1, message = "must be 1 or more")
        @Max(value = 9_007_199_254_740_991L, message = "is too large") Long seq,          // 2^53 - 1: Lua's and JavaScript's numbers
        @NotNull(message = "is required") @Latitude Double lat,
        @NotNull(message = "is required") @Longitude Double lng) {

    Place place() {
        return new Place(lat, lng);
    }
}
