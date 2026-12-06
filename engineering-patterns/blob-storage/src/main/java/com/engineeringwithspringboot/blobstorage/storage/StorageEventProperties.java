package com.engineeringwithspringboot.blobstorage.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param token     shared secret storage sends as {@code Authorization: Bearer <token>}
 *                  with every event POST to {@code /storage-events}
 * @param targetArn the storage-side webhook target to subscribe the bucket to;
 *                  blank means the app does not subscribe
 */
@ConfigurationProperties(prefix = "storage.events")
public record StorageEventProperties(String token, String targetArn) {

    public boolean subscribe() {
        return targetArn != null && !targetArn.isBlank();
    }
}
