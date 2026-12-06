package com.engineeringwithspringboot.contention;

/**
 * One way of selling a seat from an event's counter. Each implementation is a
 * Spring bean whose name is the key used in {@code ?strategy=...} and in the
 * contract tests, e.g. {@code @Component("naive")}.
 *
 * <p>Counter strategies, in episode order (see the module README for the roadmap):
 * <ol>
 *   <li>{@code naive} - read, check in Java, write back (broken: lost updates)</li>
 *   <li>{@code conditional-write} - {@code UPDATE ... WHERE available_seats > 0}, insert gated on rows changed</li>
 *   <li>{@code optimistic} (ep 5) - version column + retry loop</li>
 *   <li>{@code limit-naive}, {@code limit-serializable}, {@code limit-customer-counter} (ep 6) - per-customer limit</li>
 *   <li>{@code queue} (ep 8) - one writer per hot event</li>
 * </ol>
 *
 * <p>Other episodes use their own interfaces: {@code seats.SeatBookingStrategy} (ep 3),
 * {@code seats.BlockBookingStrategy} (ep 4), {@code holds.SeatHoldStrategy} (ep 7) and
 * {@code inventory.InventoryStrategy} (ep 9).
 */
public interface BookingStrategy {

    BookingResult book(long eventId, String userId);
}
