package com.engineeringwithspringboot.kafka.rebuild;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Episode 9's clock. Real values are days; the contract tests compress them to seconds so the broker's
 * cleanup runs while the test watches (application.yaml and the test annotation set them).
 *
 * @param retention how long a delete-policy topic keeps a record
 * @param segment   how long a segment stays open; only closed segments are deleted or compacted
 */
@ConfigurationProperties("parcels.status")
public record StatusLogProperties(Duration retention, Duration segment) {
}
