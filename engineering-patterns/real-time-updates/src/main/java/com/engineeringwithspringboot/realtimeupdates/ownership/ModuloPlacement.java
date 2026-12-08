package com.engineeringwithspringboot.realtimeupdates.ownership;

import java.util.List;

/**
 * Episode 7, broken on purpose (for scaling). {@code hash(room) mod N}. Every room has exactly one
 * owner, which is what per-room state needs.
 *
 * <p>Why it breaks: change N and almost every room changes owner. Going from 3 to 4 instances, a
 * room stays put only if its hash gives the same answer mod 3 and mod 4: about 1 in 4. So about
 * 75% of the connections are cut and their rooms' state rebuilt elsewhere, all at once.
 */
class ModuloPlacement implements Placement {

    @Override
    public String ownerOf(long roomId, List<String> members) {
        return members.get((int) Math.floorMod(Placement.hash("room:" + roomId), (long) members.size()));
    }
}
