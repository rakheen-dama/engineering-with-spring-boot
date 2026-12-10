package com.engineeringwithspringboot.apidesign.booking;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

/** {@code POST /events/{id}/bookings} body: how many seats, in which section. */
public record BookingRequest(@NotBlank String section, @Min(1) @Max(10) int quantity) {
}
