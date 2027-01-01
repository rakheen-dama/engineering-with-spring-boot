package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

/** A partition isn't where the writer thought it was: somebody else has counted it meanwhile. Nothing is written. */
public final class PositionMoved extends RuntimeException {

    PositionMoved(int partition, String topicId, long from) {
        super("partition " + partition + " isn't at " + from + " of topic " + topicId + " any more");
    }
}
