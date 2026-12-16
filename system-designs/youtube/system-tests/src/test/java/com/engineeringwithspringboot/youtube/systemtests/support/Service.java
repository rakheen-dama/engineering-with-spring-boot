package com.engineeringwithspringboot.youtube.systemtests.support;

import com.engineeringwithspringboot.youtube.gateway.GatewayApplication;
import com.engineeringwithspringboot.youtube.processing.ProcessingApplication;
import com.engineeringwithspringboot.youtube.video.VideoApplication;

/** The design's services, in the order they start. */
public enum Service {

    VIDEO(VideoApplication.class, VideoApplication.CONFIG_NAME, "videos"),
    PROCESSING(ProcessingApplication.class, ProcessingApplication.CONFIG_NAME, null),
    GATEWAY(GatewayApplication.class, GatewayApplication.CONFIG_NAME, null);

    final Class<?> main;
    final String configName;
    /** Its database and user (postgres/init.sql), or null. */
    final String database;

    Service(Class<?> main, String configName, String database) {
        this.main = main;
        this.configName = configName;
        this.database = database;
    }
}
