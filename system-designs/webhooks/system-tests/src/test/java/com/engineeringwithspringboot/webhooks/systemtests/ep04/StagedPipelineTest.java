package com.engineeringwithspringboot.webhooks.systemtests.ep04;

/** ✅ The consumer records deliveries; the workers deliver, a few at a time per endpoint. */
class StagedPipelineTest extends PipelineContract {

    @Override
    protected String pipeline() {
        return "staged";
    }
}
