package com.engineeringwithspringboot.showcase.contention.app.orders;

import com.engineeringwithspringboot.showcase.contention.app.limits.CustomerLimit;
import com.engineeringwithspringboot.showcase.contention.app.seats.SeatLabel;
import com.engineeringwithspringboot.showcase.contention.app.support.Buyers;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * What a buyer asks for in one go: seats by name <em>or</em> the best ones available next to each other, and standing
 * tickets with either or on their own. All of it is held, or nothing is.
 *
 * @param seats         seats by label, e.g. A1, A2
 * @param bestAvailable this many seats next to each other, the server's choice; 0 or absent: none
 * @param standing      this many standing tickets; 0 or absent: none
 */
public record HoldRequest(
        @NotNull @Pattern(regexp = Buyers.PATTERN, message = Buyers.MESSAGE) String buyer,
        @Size(max = CustomerLimit.MAX) List<@NotNull @Pattern(regexp = SeatLabel.PATTERN, message = SeatLabel.MESSAGE) String> seats,
        @Min(0) @Max(CustomerLimit.MAX) Integer bestAvailable,
        @Min(0) @Max(CustomerLimit.MAX) Integer standing) {

    public HoldRequest {
        seats = seats == null ? List.of() : seats;
        bestAvailable = bestAvailable == null ? 0 : bestAvailable;
        standing = standing == null ? 0 : standing;
    }

    public static HoldRequest seats(String buyer, String... labels) {
        return new HoldRequest(buyer, List.of(labels), 0, 0);
    }

    public static HoldRequest best(String buyer, int together) {
        return new HoldRequest(buyer, List.of(), together, 0);
    }

    public static HoldRequest standing(String buyer, int quantity) {
        return new HoldRequest(buyer, List.of(), 0, quantity);
    }

    boolean seating() {
        return !seats.isEmpty() || bestAvailable > 0;
    }

    int tickets() {
        return seats.size() + bestAvailable + standing;
    }
}
