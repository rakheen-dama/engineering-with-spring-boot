package com.engineeringwithspringboot.youtube.processing.workflow;

import com.engineeringwithspringboot.youtube.processing.workflow.Model.MediaDoc;
import com.engineeringwithspringboot.youtube.processing.workflow.Model.VideoJob;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/** One video's processing, from the uploaded file to published media. */
@WorkflowInterface
public interface ProcessVideoWorkflow {

    @WorkflowMethod
    MediaDoc process(VideoJob job);
}
