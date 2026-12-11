package com.engineeringwithspringboot.consistenthashing.nodes;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code ewsb.nodes}: the cache nodes' addresses, named {@code node-1}, {@code node-2}, ... in order.
 * {@code ewsb.members}: the demo's starting membership. {@code ewsb.command-timeout}: how long a command to a node
 * that stopped answering waits before it fails.
 */
@ConfigurationProperties("ewsb")
public record NodeSettings(List<String> nodes, List<String> members, Duration commandTimeout) {

    public static String name(int index) {
        return "node-" + (index + 1);
    }
}
