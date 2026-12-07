package com.engineeringwithspringboot.scalingwrites.live;

import com.engineeringwithspringboot.scalingwrites.ScalingWritesProperties;
import com.engineeringwithspringboot.scalingwrites.kafka.Topics;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.SmartLifecycle;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.MessageListener;
import org.springframework.stereotype.Component;

/**
 * Episode 9, the way down. M broadcast nodes each read every snapshot (each is its own consumer
 * group) and push it to the viewers assigned to them by a {@link ConsistentHashRing}. The root
 * writes one snapshot; M nodes read it; each node updates only its own share of the viewers.
 *
 * <p>Demo shortcut: the nodes are consumers inside this app and the viewers are objects. In
 * production each node is a server holding viewers' WebSocket/SSE connections.
 */
@Component
public class BroadcastNodes implements SmartLifecycle {

    private final ConsistentHashRing ring;
    private final List<Map<Long, Viewer>> viewersByNode = new ArrayList<>();
    private final List<AtomicLong> snapshotsByNode = new ArrayList<>();
    private final List<ConcurrentMessageListenerContainer<String, String>> containers = new ArrayList<>();
    private volatile boolean running;

    public BroadcastNodes(ScalingWritesProperties props,
                          @Qualifier("kafkaListenerContainerFactory") ConcurrentKafkaListenerContainerFactory<String, String> factory) {
        int nodes = props.live().broadcastNodes();
        this.ring = new ConsistentHashRing(nodes);
        for (int node = 0; node < nodes; node++) {
            var viewers = new ConcurrentHashMap<Long, Viewer>();
            var received = new AtomicLong();
            viewersByNode.add(viewers);
            snapshotsByNode.add(received);
            var container = factory.createContainer(Topics.LIVE_SNAPSHOTS);
            container.getContainerProperties().setGroupId("broadcast-node-" + node);
            container.getContainerProperties().setMessageListener((MessageListener<String, String>) record -> {
                received.incrementAndGet();
                var totals = Deltas.decode(record.value());
                viewers.values().forEach(viewer -> viewer.show(totals));
            });
            containers.add(container);
        }
    }

    public Viewer join(long viewerId) {
        return viewersByNode.get(ring.nodeFor(viewerId)).computeIfAbsent(viewerId, Viewer::new);
    }

    public int nodeOf(long viewerId) {
        return ring.nodeFor(viewerId);
    }

    public int nodes() {
        return viewersByNode.size();
    }

    public long snapshotsReceived(int node) {
        return snapshotsByNode.get(node).get();
    }

    @Override
    public void start() {
        containers.forEach(ConcurrentMessageListenerContainer::start);
        running = true;
    }

    @Override
    public void stop() {
        containers.forEach(ConcurrentMessageListenerContainer::stop);
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
