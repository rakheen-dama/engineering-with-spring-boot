package com.engineeringwithspringboot.digitalwallet.wallet.shard;

import java.util.UUID;

/**
 * Account ids carry their shard ({@code acc_<shard>_<random>}), so a request is routed without a lookup. A hot
 * account's sub-accounts are {@code <id>.<n>}. System accounts ({@code sys:...}) exist once on every shard.
 */
public final class AccountIds {

    public static final String FUNDING = "sys:funding";        // money that came in from the network (top-ups)
    public static final String IN_TRANSIT = "sys:in-transit";  // cash-outs held, not yet paid or reversed
    public static final String PAID_OUT = "sys:paid-out";      // money the network has paid out

    private AccountIds() {
    }

    public static String newUserAccount(int shard) {
        return "acc_" + shard + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    public static String child(String parent, int n) {
        return parent + "." + n;
    }

    /** What this shard owes {@code other} for cross-shard transfers still on their way (episode 12). */
    public static String dueTo(int other) {
        return "sys:due-to:" + other;
    }

    /** What {@code other} has sent this shard. Across the two shards, due-to and due-from add up to zero. */
    public static String dueFrom(int other) {
        return "sys:due-from:" + other;
    }

    public static boolean isSystem(String id) {
        return id.startsWith("sys:");
    }

    /** The shard a user's account lives on, or -1 for a system account (on every shard). */
    public static int shardOf(String id) {
        if (!id.startsWith("acc_")) {
            return -1;
        }
        var end = id.indexOf('_', 4);
        try {
            return end < 0 ? -1 : Integer.parseInt(id.substring(4, end));
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
