package com.engineeringwithspringboot.consistenthashing.placement;

import java.util.List;

/** Where keys live for one membership: an immutable answer to "which node owns this key?". */
public interface Layout {

    List<String> members();

    String owner(String key);

    /** How many entries a client must hold, and agree on with every other client, to route a key. */
    int routingEntries();
}
