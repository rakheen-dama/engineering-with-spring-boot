package com.engineeringwithspringboot.redis.lock;

/** Lua runs as one command: no other client's command can land between the GET and the DEL. */
public final class LockScripts {

    /** Delete the lock only if it still holds the caller's token. Returns 1 if deleted. */
    public static final String RELEASE_IF_OWNER = """
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              return redis.call('DEL', KEYS[1])
            end
            return 0
            """;

    private LockScripts() {
    }
}
