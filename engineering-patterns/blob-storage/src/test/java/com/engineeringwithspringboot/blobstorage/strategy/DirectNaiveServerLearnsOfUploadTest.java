package com.engineeringwithspringboot.blobstorage.strategy;

import com.engineeringwithspringboot.blobstorage.ServerLearnsOfUploadContractTest;
import org.junit.jupiter.api.Tag;

// Expected to fail: the naive direct upload only learns of an upload from the client's
// callback, so a client that walks away leaves the record PENDING.
@Tag("known-broken")
class DirectNaiveServerLearnsOfUploadTest extends ServerLearnsOfUploadContractTest {

    @Override
    protected String strategy() {
        return "direct-naive";
    }
}
