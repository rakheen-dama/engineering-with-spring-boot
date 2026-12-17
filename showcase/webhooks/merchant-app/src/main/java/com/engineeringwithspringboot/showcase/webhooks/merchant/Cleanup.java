package com.engineeringwithspringboot.showcase.webhooks.merchant;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Forgets processed webhook-ids after the dedupe window, and old entries of the request log. */
@Component
class Cleanup {

    private final JdbcClient jdbc;
    private final MerchantProperties properties;

    Cleanup(JdbcClient jdbc, MerchantProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    @Scheduled(cron = "${merchant.cleanup-cron:0 40 3 * * *}")
    public void run() {
        jdbc.sql("DELETE FROM processed WHERE processed_at < now() - make_interval(secs => :keep)")
                .param("keep", properties.dedupeWindow().toSeconds()).update();
        jdbc.sql("DELETE FROM received WHERE at < now() - make_interval(secs => :keep)")
                .param("keep", properties.receivedRetention().toSeconds()).update();
    }
}
