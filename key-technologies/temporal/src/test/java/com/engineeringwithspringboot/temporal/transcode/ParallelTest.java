package com.engineeringwithspringboot.temporal.transcode;

class ParallelTest extends TranscodeContractTest {

    @Override
    String strategy() {
        return "parallel";
    }
}
