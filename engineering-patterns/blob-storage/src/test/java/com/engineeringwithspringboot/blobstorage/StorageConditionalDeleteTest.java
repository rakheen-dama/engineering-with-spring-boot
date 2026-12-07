package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.io.ByteArrayInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

// Rejecting an oversized upload deletes "the object we measured", not whatever is under the
// key by then. That relies on storage honouring If-Match on DeleteObject. These tests prove
// the storage server under test does, so FileService cannot quietly fall back to deleting
// a replacement on a server that ignores the header.
@BlobStorageIntegrationTest
class StorageConditionalDeleteTest {

    @Autowired StorageClient storage;

    @Test
    void aDeleteForAnOlderVersionIsRefused_andTheNewerObjectStays() {
        var key = "conditional-delete-test/replaced.bin";
        put(key, new byte[10_000]);
        var measured = storage.describe(key);
        put(key, new byte[100]);                    // replaced after it was measured

        assertThat(storage.deleteIfUnchanged(key, measured.etag())).as("delete of the measured version").isFalse();
        assertThat(storage.exists(key)).as("the replacement is still stored").isTrue();
        assertThat(storage.describe(key).size()).isEqualTo(100);
    }

    @Test
    void aDeleteForTheCurrentVersionSucceeds() {
        var key = "conditional-delete-test/current.bin";
        put(key, new byte[10_000]);
        var measured = storage.describe(key);

        assertThat(storage.deleteIfUnchanged(key, measured.etag())).isTrue();
        assertThat(storage.exists(key)).isFalse();
    }

    private void put(String key, byte[] bytes) {
        storage.upload(key, new ByteArrayInputStream(bytes), "application/octet-stream", bytes.length);
    }
}
