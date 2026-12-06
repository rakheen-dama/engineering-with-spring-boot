package com.engineeringwithspringboot.blobstorage.strategy;

import com.engineeringwithspringboot.blobstorage.BlobTestSupport;
import com.engineeringwithspringboot.blobstorage.UploadContractTest;
import com.engineeringwithspringboot.blobstorage.UploadInstruction;
import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class DirectNaiveUploadStrategyTest extends UploadContractTest {

    @Override
    protected String strategy() {
        return "direct-naive";
    }

    @Override
    protected void transferBytes(UploadInstruction instruction, byte[] content) throws Exception {
        var direct = (UploadInstruction.DirectUpload) instruction;
        BlobTestSupport.put(direct.presignedUrl(), direct.contentType(), content);
    }
}
