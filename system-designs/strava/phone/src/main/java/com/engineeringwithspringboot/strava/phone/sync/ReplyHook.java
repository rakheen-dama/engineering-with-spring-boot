package com.engineeringwithspringboot.strava.phone.sync;

import java.io.IOException;

/**
 * Test-only seam: called when the server's reply arrives, before the phone sees it. Throwing loses the reply on the
 * way: the server did the work and the phone doesn't know. None in the app.
 */
public interface ReplyHook {

    void replied(String method, String path) throws IOException;
}
