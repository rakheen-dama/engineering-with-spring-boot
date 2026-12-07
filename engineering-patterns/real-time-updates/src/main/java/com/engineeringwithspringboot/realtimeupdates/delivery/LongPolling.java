package com.engineeringwithspringboot.realtimeupdates.delivery;

import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import java.util.List;
import org.springframework.web.context.request.async.DeferredResult;

/** Episode 3: the same question, but the server holds the request until there is an answer. */
public interface LongPolling extends Delivery {

    DeferredResult<List<Message>> await(long roomId, long after);
}
