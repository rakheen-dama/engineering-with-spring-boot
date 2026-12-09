package com.engineeringwithspringboot.kafka.groups;

import org.springframework.stereotype.Component;

/**
 * One group per service: each service gets its own committed offsets and reads every event. Inside a
 * service, more instances with the same group id share the work (queue); across services the log is a
 * stream that each one replays at its own pace.
 */
@Component("group-per-service")
class GroupPerService implements GroupLayout {

    @Override
    public String groupId(String service) {
        return "parcels-" + service;
    }
}
