package com.engineeringwithspringboot.contention.inventory;

import java.time.Duration;

/**
 * Episode 9: interchangeable stock. Nobody buys "hoodie #37"; they buy any one
 * of 500 identical hoodies. Bean name = strategy key.
 */
public interface InventoryStrategy {

    /** Hold {@code quantity} units for {@code ttl} while the buyer pays. */
    ReserveResult reserve(long itemId, String userId, int quantity, Duration ttl);

    /** Payment succeeded: permanently deduct the held units. False if the hold expired or was used. */
    boolean claim(long holdId);

    /** Payment failed or buyer left: give the units back now instead of waiting for expiry. */
    boolean release(long holdId);
}
