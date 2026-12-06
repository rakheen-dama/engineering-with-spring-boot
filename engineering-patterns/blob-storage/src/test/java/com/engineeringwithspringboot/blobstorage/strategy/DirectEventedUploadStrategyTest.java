package com.engineeringwithspringboot.blobstorage.strategy;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.blobstorage.BlobTestSupport;
import com.engineeringwithspringboot.blobstorage.StorageEventsIntegrationTest;
import com.engineeringwithspringboot.blobstorage.UploadContractTest;
import com.engineeringwithspringboot.blobstorage.UploadInstruction;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;

// The upload contract, with storage events really on: the event and the client's
// callback race to settle each file, which is exactly the production situation.
@StorageEventsIntegrationTest
class DirectEventedUploadStrategyTest extends UploadContractTest {

    @LocalServerPort int appPort;

    @Override
    protected String strategy() {
        return "direct-evented";
    }

    @Override
    protected void transferBytes(UploadInstruction instruction, byte[] content) throws Exception {
        var direct = (UploadInstruction.DirectUpload) instruction;
        BlobTestSupport.put(direct.presignedUrl(), direct.contentType(), content);
    }

    // Guards the setup: without a running web server, storage events could not reach
    // the app and this class would silently test the callback path only.
    @Test
    void runsWithAWebServerStorageCanReach() {
        assertThat(appPort).isPositive();
    }
}
