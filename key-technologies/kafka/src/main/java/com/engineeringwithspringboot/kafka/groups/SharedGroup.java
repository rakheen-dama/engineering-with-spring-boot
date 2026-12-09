package com.engineeringwithspringboot.kafka.groups;

import org.springframework.stereotype.Component;

/**
 * ❌ Every service uses the same group id (a copied config, a default left in place). Kafka treats the
 * services as workers of one application and splits the partitions between them: each service sees only
 * part of the events, and no error is ever raised.
 */
@Component("shared-group")
class SharedGroup implements GroupLayout {

    @Override
    public String groupId(String service) {
        return "parcel-events";
    }
}
