package com.engineeringwithspringboot.consistenthashing.web;

import com.engineeringwithspringboot.consistenthashing.nodes.CacheNodes;
import com.engineeringwithspringboot.consistenthashing.nodes.NodeSettings;
import com.engineeringwithspringboot.consistenthashing.placement.Layout;
import com.engineeringwithspringboot.consistenthashing.placement.Placement;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** The demo's current layout per placement option, starting from {@code ewsb.members}. */
@Component
class ClusterState {

    private final Map<String, Placement> placements;
    private final CacheNodes nodes;
    private final List<String> initialMembers;
    private final Map<String, Layout> layouts = new HashMap<>();

    ClusterState(Map<String, Placement> placements, CacheNodes nodes, NodeSettings settings) {
        this.placements = placements;
        this.nodes = nodes;
        this.initialMembers = List.copyOf(settings.members());
    }

    synchronized Layout layout(String strategy) {
        var placement = Strategies.pick(placements, strategy);
        return layouts.computeIfAbsent(strategy, s -> placement.layout(initialMembers));
    }

    synchronized Layout resize(String strategy, List<String> members) {
        if (members.isEmpty() || !nodes.names().containsAll(members) || new HashSet<>(members).size() != members.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "members must be distinct names from " + nodes.names() + ", at least one");
        }
        var resized = Strategies.pick(placements, strategy).resize(layout(strategy), members);
        layouts.put(strategy, resized);
        return resized;
    }
}
