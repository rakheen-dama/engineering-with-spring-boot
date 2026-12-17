package com.engineeringwithspringboot.topk.systemtests.support;

import com.engineeringwithspringboot.topk.counter.CounterApplication;
import com.engineeringwithspringboot.topk.gateway.GatewayApplication;
import com.engineeringwithspringboot.topk.ingest.IngestApplication;
import com.engineeringwithspringboot.topk.reads.TopKApplication;

/** The design's services, in the order they start (topk-service calls counter-service in episodes 1-2). */
public enum Service {

    COUNTER(CounterApplication.class, CounterApplication.CONFIG_NAME),
    TOPK(TopKApplication.class, TopKApplication.CONFIG_NAME),
    INGEST(IngestApplication.class, IngestApplication.CONFIG_NAME),
    GATEWAY(GatewayApplication.class, GatewayApplication.CONFIG_NAME);

    final Class<?> main;
    final String configName;

    Service(Class<?> main, String configName) {
        this.main = main;
        this.configName = configName;
    }
}
