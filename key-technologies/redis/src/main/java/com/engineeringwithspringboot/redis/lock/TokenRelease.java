package com.engineeringwithspringboot.redis.lock;

import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.sync.RedisCommands;
import org.springframework.stereotype.Component;

/**
 * ✅ Release with a Lua compare-and-delete: delete the key only if it still holds my token. Checking in
 * Java first (GET, compare, DEL) would reopen the gap between two commands; the script closes it.
 */
@Component("token-release")
class TokenRelease extends SetNxLock {

    TokenRelease(RedisCommands<String, String> redis) {
        super(redis);
    }

    @Override
    public boolean release(String name, String token) {
        Long deleted = redis.eval(LockScripts.RELEASE_IF_OWNER, ScriptOutputType.INTEGER, new String[] {Lock.key(name)}, token);
        return deleted == 1;
    }
}
