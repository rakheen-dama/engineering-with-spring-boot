package com.engineeringwithspringboot.realtimeupdates.delivery;

import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import com.engineeringwithspringboot.realtimeupdates.messages.NewMessage;

/**
 * Hop 1: how a client hears about new messages. One bean per {@code ?strategy=} key. Each
 * transport adds its own read side: {@link Polling}, {@link LongPolling}, {@link Streaming},
 * {@link Socket}.
 */
public interface Delivery {

    /** The write path. Every strategy but {@code poll-naive} uses {@code MessageStore.append}. */
    Message post(long roomId, NewMessage message);
}
