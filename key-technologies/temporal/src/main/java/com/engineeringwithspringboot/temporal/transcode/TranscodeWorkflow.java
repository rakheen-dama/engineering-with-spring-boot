package com.engineeringwithspringboot.temporal.transcode;

import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.util.List;

/** Episode 7: transcode every segment of an upload, then publish the renditions in order. */
@WorkflowInterface
public interface TranscodeWorkflow {

    @WorkflowMethod
    List<String> transcode(String videoId, int segments);
}
