package com.engineeringwithspringboot.realtimeupdates.delivery;

import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import java.util.List;

/** Episodes 1-2: the client asks every few seconds, "anything after my cursor?". */
public interface Polling extends Delivery {

    List<Message> fetch(long roomId, long after);
}
