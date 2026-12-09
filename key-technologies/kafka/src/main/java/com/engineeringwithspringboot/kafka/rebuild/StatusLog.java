package com.engineeringwithspringboot.kafka.rebuild;

import java.util.Map;

/**
 * Episode 9: the topic of parcel statuses (key = parcel, value = its status) that a new tracking-view
 * instance rebuilds itself from. Strategies differ only in how the broker cleans that topic up.
 */
public interface StatusLog {

    Map<String, String> topicConfig();
}
