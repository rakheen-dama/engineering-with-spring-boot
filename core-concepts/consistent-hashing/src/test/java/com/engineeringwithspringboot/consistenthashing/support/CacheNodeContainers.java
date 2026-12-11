package com.engineeringwithspringboot.consistenthashing.support;

import java.util.ArrayList;
import java.util.List;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.lifecycle.Startable;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.DockerImageName;

/** The six cache nodes, the same servers compose.yaml starts, started side by side. Episode 5 pauses one. */
public class CacheNodeContainers implements Startable {

    private final List<GenericContainer<?>> nodes = new ArrayList<>();

    public CacheNodeContainers(DockerImageName image, int count) {
        for (int i = 0; i < count; i++) {
            nodes.add(new GenericContainer<>(image)
                    .withCommand("redis-server", "--save", "", "--appendonly", "no")
                    .withExposedPorts(6379));
        }
    }

    public int count() {
        return nodes.size();
    }

    public String uri(int index) {
        var node = nodes.get(index);
        return "redis://%s:%d".formatted(node.getHost(), node.getMappedPort(6379));
    }

    /** {@code docker pause}: the server stops answering, its connections stay open. A crashed or partitioned node, to a client. */
    public void pause(int index) {
        DockerClientFactory.instance().client().pauseContainerCmd(nodes.get(index).getContainerId()).exec();
    }

    public void unpause(int index) {
        DockerClientFactory.instance().client().unpauseContainerCmd(nodes.get(index).getContainerId()).exec();
    }

    @Override
    public void start() {
        Startables.deepStart(nodes).join();
    }

    @Override
    public void stop() {
        nodes.forEach(GenericContainer::stop);
    }
}
