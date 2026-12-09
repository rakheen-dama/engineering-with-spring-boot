package com.engineeringwithspringboot.kafka.groups;

/**
 * Episode 2: which consumer group each service joins. Within one group every partition has one owner,
 * so a group is a queue: each record goes to one member. Different groups each read the whole log.
 */
public interface GroupLayout {

    String groupId(String service);
}
