package com.engineeringwithspringboot.consistenthashing.placement;

import io.lettuce.core.cluster.SlotHash;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Episode 3: fixed hash slots, as in Redis Cluster. A key's slot never changes ({@code CRC16(key) mod 16384},
 * the same function Redis Cluster uses); a table says which node holds each slot. Balance is as exact as
 * 16,384 slots allow, and a change moves only the slots it hands over. The cost: the table is state, so every
 * client must hold the same 16,384 entries.
 */
@Component("slots")
public class Slots implements Placement {

    public static final int SLOTS = SlotHash.SLOT_COUNT;

    /** Contiguous ranges, as {@code redis-cli --cluster create} assigns them. */
    @Override
    public Layout layout(List<String> members) {
        var owners = new String[SLOTS];
        for (int slot = 0; slot < SLOTS; slot++) owners[slot] = members.get((int) ((long) slot * members.size() / SLOTS));
        return new SlotTable(List.copyOf(members), owners);
    }

    /**
     * Keeps every slot it can: a member keeps its slots up to its new fair share. Slots of a node that left, and
     * slots above a member's share, are dealt round-robin to the members below their share.
     */
    @Override
    public Layout resize(Layout current, List<String> members) {
        if (!(current instanceof SlotTable table)) return layout(members);
        var quota = new HashMap<String, Integer>();
        for (int i = 0; i < members.size(); i++) quota.put(members.get(i), SLOTS / members.size() + (i < SLOTS % members.size() ? 1 : 0));

        var owners = new String[SLOTS];
        var held = new HashMap<String, Integer>();
        var handOver = new ArrayList<Integer>();
        for (int slot = 0; slot < SLOTS; slot++) {
            var owner = table.owners[slot];
            if (quota.containsKey(owner) && held.getOrDefault(owner, 0) < quota.get(owner)) {
                owners[slot] = owner;
                held.merge(owner, 1, Integer::sum);
            } else {
                handOver.add(slot);
            }
        }
        int next = 0;
        for (int slot : handOver) {
            String receiver;
            do receiver = members.get(next++ % members.size());
            while (held.getOrDefault(receiver, 0) >= quota.get(receiver));
            owners[slot] = receiver;
            held.merge(receiver, 1, Integer::sum);
        }
        return new SlotTable(List.copyOf(members), owners);
    }

    public record SlotTable(List<String> members, String[] owners) implements Layout {

        @Override
        public String owner(String key) {
            return owners[SlotHash.getSlot(key)];
        }

        @Override
        public int routingEntries() {
            return SLOTS;
        }

        public Map<String, Integer> slotsPerNode() {
            var counts = new HashMap<String, Integer>();
            for (var owner : owners) counts.merge(owner, 1, Integer::sum);
            return counts;
        }
    }
}
