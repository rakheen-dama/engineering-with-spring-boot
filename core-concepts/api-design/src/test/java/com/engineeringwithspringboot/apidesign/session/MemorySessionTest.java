package com.engineeringwithspringboot.apidesign.session;

import com.engineeringwithspringboot.apidesign.support.Api;
import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class MemorySessionTest extends StatelessContractTest {

    @Override
    protected String[] login(Api where) {
        return cookieLogin(where, tokens, "memory");
    }
}
