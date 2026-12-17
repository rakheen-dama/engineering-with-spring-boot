package com.engineeringwithspringboot.topk.systemtests.support;

import com.engineeringwithspringboot.topk.ingest.SendHooks;
import org.apache.kafka.common.KafkaException;

/**
 * view-ingest's send seam. Once {@link #armAt armed}, the next request fails after handing its view at that index to
 * the producer, as a producer whose broker went away would: the views before it may already be on their way.
 */
public final class FailSend implements SendHooks {

    private volatile int at = -1;

    public void armAt(int index) {
        at = index;
    }

    @Override
    public void afterSend(int index) {
        if (index == at) {
            at = -1;
            throw new KafkaException("test: the producer failed after view " + index);
        }
    }
}
