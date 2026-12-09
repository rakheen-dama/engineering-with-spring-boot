package com.engineeringwithspringboot.kafka.rebuild;

import com.engineeringwithspringboot.kafka.Topics;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * A new tracking-view instance starts empty and replays the status topic from the first offset still
 * stored: for every parcel, the last status it reads wins.
 */
@Component
public class TrackingViewRebuild {

    private final Topics topics;

    TrackingViewRebuild(Topics topics) {
        this.topics = topics;
    }

    public Map<String, String> rebuild(String topic) {
        var view = new HashMap<String, String>();
        for (var record : topics.readAll(topic)) {
            if (record.value() == null) view.remove(record.key());   // a tombstone deletes the parcel
            else view.put(record.key(), record.value());
        }
        return view;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(StatusLogProperties.class)
    static class Config {
    }
}
