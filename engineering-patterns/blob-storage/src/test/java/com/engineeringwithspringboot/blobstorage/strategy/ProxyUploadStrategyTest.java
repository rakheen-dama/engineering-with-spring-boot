package com.engineeringwithspringboot.blobstorage.strategy;

import com.engineeringwithspringboot.blobstorage.UploadContractTest;
import com.engineeringwithspringboot.blobstorage.UploadInstruction;
import java.io.ByteArrayInputStream;

class ProxyUploadStrategyTest extends UploadContractTest {

    @Override
    protected String strategy() {
        return "proxy";
    }

    @Override
    protected void transferBytes(UploadInstruction instruction, byte[] content) {
        fileService.uploadBytes(instruction.fileId(),
                new ByteArrayInputStream(content), content.length);
    }
}
