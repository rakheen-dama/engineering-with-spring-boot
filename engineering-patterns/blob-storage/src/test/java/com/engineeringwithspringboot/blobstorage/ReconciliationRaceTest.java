package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

// The sweep checks storage, sees nothing, and decides to fail the record.
// Before it writes, the client finishes uploading and completes the file.
// The sweep's write must not overwrite COMPLETED with FAILED.
@BlobStorageIntegrationTest
class ReconciliationRaceTest {

    @MockitoSpyBean StorageClient storage;
    @Autowired ReconciliationService reconciliation;
    @Autowired FileService fileService;
    @Autowired FileRecordRepository files;
    @Autowired JdbcClient jdbc;

    @Test
    void sweepDoesNotFailAFileThatCompletesWhileItIsBeingChecked() {
        byte[] content = new byte[64];
        var instruction = fileService.initiateUpload("proxy", "user1",
                "late.txt", "text/plain", content.length);
        var fileId = instruction.fileId();
        var key = files.findById(fileId).orElseThrow().getStorageKey();
        BlobTestSupport.backdate(jdbc, fileId, Duration.ofHours(2));

        var raced = new AtomicBoolean();
        doAnswer(invocation -> {
            if (key.equals(invocation.getArgument(0)) && raced.compareAndSet(false, true)) {
                fileService.uploadBytes(fileId, new ByteArrayInputStream(content), content.length);
                fileService.completeUpload(fileId);
                return false; // the answer the sweep got just before the client finished
            }
            return invocation.callRealMethod();
        }).when(storage).exists(anyString());

        reconciliation.reconcile(Duration.ofHours(1));

        assertThat(raced).as("the race was staged").isTrue();
        assertThat(files.findById(fileId).orElseThrow().getStatus())
                .as("a completed file must stay completed")
                .isEqualTo(FileStatus.COMPLETED);
    }
}
