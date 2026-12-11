package com.engineeringwithspringboot.dynamodb.summaries;

/**
 * Test seam: called after the projector applied a stream record and before it saved its checkpoint. Does
 * nothing in the app; tests make it throw, so the projector resumes from the previous checkpoint and reads
 * the record again.
 */
public interface ProjectorHook {

    ProjectorHook NONE = (chatId, sequenceNumber) -> {
    };

    void afterApply(String chatId, String sequenceNumber);
}
