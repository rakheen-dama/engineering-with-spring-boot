package com.engineeringwithspringboot.showcase.uber.ride.fares;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/** The latitudes are those that Redis can index. */
public record Place(
        @NotNull(message = "is required") @DecimalMin(value = "-85.05112878", message = "must be from -85.05112878 to 85.05112878")
        @DecimalMax(value = "85.05112878", message = "must be from -85.05112878 to 85.05112878") Double lat,
        @NotNull(message = "is required") @DecimalMin(value = "-180", message = "must be from -180 to 180")
        @DecimalMax(value = "180", message = "must be from -180 to 180") Double lng) {
}
