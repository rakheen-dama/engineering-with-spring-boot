package com.engineeringwithspringboot.youtube.systemtests.ep04;

import org.junit.jupiter.api.Tag;

/**
 * ❌ One activity does it all: split, every transcode in turn, package. One worker, one ffmpeg at a time however many
 * are free; and Temporal knows only that the activity started, so a crash near the end starts it over.
 */
@Tag("known-broken")
class SingleJobTest extends PipelineContract {

    @Override
    protected String pipeline() {
        return "single-job";
    }
}
