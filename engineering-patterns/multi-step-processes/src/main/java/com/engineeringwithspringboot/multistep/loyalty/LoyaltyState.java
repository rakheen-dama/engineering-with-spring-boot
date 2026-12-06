package com.engineeringwithspringboot.multistep.loyalty;

import java.util.List;

/**
 * Everything a loyalty workflow needs to carry on: its input when it starts, and
 * the snapshot it hands to its next run when it continues as new. Small on purpose:
 * order ids and amounts, never whole orders.
 */
public record LoyaltyState(String customerId, long points, Tier tier, int run, List<CompletedOrder> pending) {

    public record CompletedOrder(long orderId, long amountCents) {
    }

    public static LoyaltyState newMember(String customerId) {
        return new LoyaltyState(customerId, 0, Tier.BRONZE, 1, List.of());
    }
}
