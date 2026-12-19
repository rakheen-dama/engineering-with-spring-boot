package com.engineeringwithspringboot.strava.systemtests.support;

import com.engineeringwithspringboot.strava.phone.sync.ReplyHook;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Loses the first reply to each kind of request on its way to the phone: the server did it, the phone can't know. */
public final class LoseReplies implements ReplyHook {

    private final Set<String> lost = ConcurrentHashMap.newKeySet();

    @Override
    public void replied(String method, String path) throws IOException {
        if (lost.add(method + " " + path)) {
            throw new IOException("reply lost (test)");
        }
    }

    public int lost() {
        return lost.size();
    }
}
