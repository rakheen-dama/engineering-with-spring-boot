package com.engineeringwithspringboot.showcase.contention.crowd;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * A sale to play.
 *
 * @param scenario {@code same-seat}: everybody wants {@code seat}; {@code whole-event}: each wants one random seat;
 *                 {@code groups}: each wants {@code quantity} seats together; {@code standing-rush}: each wants
 *                 {@code quantity} standing tickets; {@code many-tabs}: one {@code customer}, every tab a different seat
 * @param buyers   how many at once (tabs, for {@code many-tabs})
 * @param pay      whether those who get a hold pay for it at once
 */
record NewRun(@NotNull Long eventId,
              @NotNull @Pattern(regexp = "same-seat|whole-event|groups|standing-rush|many-tabs",
                      message = "must be same-seat, whole-event, groups, standing-rush or many-tabs") String scenario,
              @NotNull @Min(1) @Max(1000) Integer buyers,
              @Pattern(regexp = "[A-Z]{1,2}[0-9]{1,3}", message = "must be a seat like A15") String seat,
              @Min(1) @Max(4) Integer quantity,
              @Pattern(regexp = "[a-z0-9][a-z0-9_-]{0,39}", message = "must be a buyer's name") String customer,
              boolean pay) {

    NewRun {
        seat = seat == null ? "A1" : seat;
        quantity = quantity == null ? 1 : quantity;
        customer = customer == null ? "carol" : customer;
    }
}
