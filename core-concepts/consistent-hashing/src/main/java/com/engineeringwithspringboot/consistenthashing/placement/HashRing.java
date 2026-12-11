package com.engineeringwithspringboot.consistenthashing.placement;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * A hash ring. Every node is placed at {@code pointsPerNode} positions, {@code hash("node-1#0")},
 * {@code hash("node-1#1")}, ...; a key belongs to the first point at or after its own hash, wrapping around
 * at the end. The positions follow from the member names, so the member list is all a client needs.
 */
public final class HashRing implements Layout {

    private final List<String> members;
    private final int pointsPerNode;
    private final long[] points;    // sorted positions on the ring
    private final String[] owners;  // owners[i] is the node at points[i]

    private HashRing(List<String> members, int pointsPerNode) {
        this.members = List.copyOf(members);
        this.pointsPerNode = pointsPerNode;
        record Point(long position, String node) {
        }
        var all = new ArrayList<Point>();
        for (var node : members) {
            for (int i = 0; i < pointsPerNode; i++) all.add(new Point(Hashes.hash64(node + "#" + i), node));
        }
        all.sort(Comparator.comparingLong(Point::position));
        points = all.stream().mapToLong(Point::position).toArray();
        owners = all.stream().map(Point::node).toArray(String[]::new);
    }

    public static HashRing of(List<String> members, int pointsPerNode) {
        return new HashRing(members, pointsPerNode);
    }

    @Override
    public List<String> members() {
        return members;
    }

    public int pointsPerNode() {
        return pointsPerNode;
    }

    @Override
    public String owner(String key) {
        return owners[firstPointAtOrAfter(Hashes.hash64(key))];
    }

    /** The nodes at the next {@code n} points clockwise from the key, repeats included. */
    public List<String> nextPoints(String key, int n) {
        int start = firstPointAtOrAfter(Hashes.hash64(key));
        var nodes = new ArrayList<String>(n);
        for (int i = 0; i < n; i++) nodes.add(owners[(start + i) % owners.length]);
        return nodes;
    }

    /** Walking clockwise from the key, the first {@code n} different nodes: points of a node already chosen are skipped. */
    public List<String> distinctNodes(String key, int n) {
        int start = firstPointAtOrAfter(Hashes.hash64(key));
        var nodes = new LinkedHashSet<String>();
        for (int i = 0; i < owners.length && nodes.size() < Math.min(n, members.size()); i++) {
            nodes.add(owners[(start + i) % owners.length]);
        }
        return List.copyOf(nodes);
    }

    @Override
    public int routingEntries() {
        return members.size();
    }

    /** The fraction of the ring each node owns: the arcs ending at its points, added up. */
    public Map<String, Double> arcShares() {
        var shares = new HashMap<String, Double>();
        for (int i = 0; i < points.length; i++) {
            long arc = points[i] - points[(i - 1 + points.length) % points.length];  // wraps modulo 2^64
            double unsigned = arc >= 0 ? arc : arc + 0x1p64;
            shares.merge(owners[i], points.length == 1 ? 1.0 : unsigned / 0x1p64, Double::sum);
        }
        return shares;
    }

    private int firstPointAtOrAfter(long hash) {
        int i = Arrays.binarySearch(points, hash);
        if (i < 0) i = -i - 1;
        return i == points.length ? 0 : i;
    }
}
