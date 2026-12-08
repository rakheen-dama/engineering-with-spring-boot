package com.engineeringwithspringboot.realtimeupdates.ownership;

import com.engineeringwithspringboot.realtimeupdates.RealTimeProperties;
import com.engineeringwithspringboot.realtimeupdates.fanout.Fanout;
import com.engineeringwithspringboot.realtimeupdates.fanout.LocalSubscribers;
import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** {@code realtime.fanout=modulo} or {@code ring}: membership, a placement, and the owner-routed fan-out. */
@Configuration(proxyBeanMethods = false)
@OnOwnedFanout
class OwnershipWiring {

    @Bean
    Membership membership(StringRedisTemplate redis, TaskScheduler scheduler, RealTimeProperties properties) {
        return new Membership(redis, scheduler, properties);
    }

    @Bean
    Fanout fanout(LocalSubscribers local, Membership membership, RealTimeProperties properties) {
        Placement placement = switch (properties.fanout()) {
            case "modulo" -> new ModuloPlacement();
            case "ring" -> new RingPlacement(properties.ringVnodes());
            default -> throw new IllegalStateException(properties.fanout());
        };
        return new OwnedFanout(local, membership, placement);
    }

    /** Instance-to-instance calls. Not for clients: a real deployment keeps these off the public listener. */
    @RestController
    @OnOwnedFanout
    static class Internal {

        private final LocalSubscribers local;
        private final Membership membership;

        Internal(LocalSubscribers local, Membership membership) {
            this.local = local;
            this.membership = membership;
        }

        @PostMapping("/internal/rooms/{roomId}/deliver")
        void deliver(@PathVariable long roomId, @RequestBody Message message) {
            local.dispatch(message);
        }

        @GetMapping("/internal/members")
        List<String> members() {
            return membership.members();
        }
    }
}
