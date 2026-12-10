package com.engineeringwithspringboot.apidesign.session;

import com.engineeringwithspringboot.apidesign.security.Caller;
import java.time.Duration;
import java.util.Optional;

/**
 * Episode 10: where a server-side session lives. Beans are named by {@code ?session=} at login; the cookie then
 * carries the store's name, so later requests need no parameter. The third option, {@code jwt}, is no session:
 * the client sends its token every time and no store is involved.
 */
public interface SessionStore {

    String PARAMETER = "session";

    String create(Caller caller, Duration ttl);

    Optional<Caller> find(String id);

    void revoke(String id);
}
